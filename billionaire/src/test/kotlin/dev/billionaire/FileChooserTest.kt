package dev.billionaire

import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.testing.Offscreen
import dev.billionaire.widgets.Column
import dev.billionaire.widgets.PathField
import dev.billionaire.widgets.PathMode
import dev.billionaire.widgets.choosePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileChooserTest {
    /** tmp/ { docs/ { notes.txt, report.md }, src/, readme.txt, .secret } */
    private fun tree(): Path {
        val root = Files.createTempDirectory("chooser")
        Files.createDirectories(root.resolve("docs"))
        Files.createDirectories(root.resolve("src"))
        Files.writeString(root.resolve("docs/notes.txt"), "n")
        Files.writeString(root.resolve("docs/report.md"), "r")
        Files.writeString(root.resolve("readme.txt"), "r")
        Files.writeString(root.resolve(".secret"), "s")
        return root
    }

    private fun app(): Pair<App, dev.billionaire.render.text.TextBackend> {
        val app = App("test", config = AppConfig())
        val backend = Offscreen.textBackend(90, 30)
        Offscreen.render(app, backend, Column())
        return app to backend
    }

    private fun App.key(k: Key, cp: Int = 0) = dispatch(KeyEvent(k, cp))
    private fun App.type(s: String) = s.forEach { dispatch(KeyEvent(Key.Character, it.code)) }

    private fun screen(app: App, backend: dev.billionaire.render.text.TextBackend): String {
        Offscreen.render(app, backend)
        return backend.buffer.toPlainText()
    }

    @Test
    fun navigateIntoFolderAndPickFile() {
        val root = tree()
        val (app, backend) = app()
        var result: Path? = null
        app.choosePath(start = root) { result = it }
        val text = screen(app, backend)
        assertTrue("docs/" in text && "src/" in text && "readme.txt" in text)
        assertFalse(".secret" in text, "hidden files are not listed by default")
        // list: ../, docs/, src/, readme.txt -> open docs/
        app.key(Key.Down)
        app.key(Key.Enter)
        assertTrue("notes.txt" in screen(app, backend))
        // ../, notes.txt, report.md -> pick report.md
        app.key(Key.Down)
        app.key(Key.Down)
        app.key(Key.Enter)
        assertEquals(root.resolve("docs/report.md").toRealPath(), result?.toRealPath())
        assertFalse(app.dialogOpen)
    }

    @Test
    fun backspaceGoesUpAndTypedPathsWork() {
        val root = tree()
        val (app, backend) = app()
        var result: Path? = null
        app.choosePath(start = root.resolve("docs")) { result = it }
        app.key(Key.Backspace)
        assertTrue("readme.txt" in screen(app, backend), "Backspace shows the parent folder")
        // Tab to the name field and type a relative path
        app.key(Key.Tab)
        app.type("docs/notes.txt")
        app.key(Key.Enter)
        assertEquals(root.resolve("docs/notes.txt").toRealPath(), result?.toRealPath())
    }

    @Test
    fun directoryModeAndExtensionsAndCancel() {
        val root = tree()
        val (app, backend) = app()
        var result: Path? = Path.of("unset")
        app.choosePath(mode = PathMode.Directory, start = root) { result = it }
        val text = screen(app, backend)
        assertFalse("readme.txt" in text, "folder mode lists folders only")
        app.key(Key.Down) // docs/
        app.dispatch(KeyEvent(Key.Character, 's'.code, alt = true)) // &Select
        assertEquals(root.resolve("docs").toRealPath(), result?.toRealPath())

        app.choosePath(start = root, extensions = listOf("md")) { result = it }
        app.key(Key.Down)
        app.key(Key.Enter) // into docs/
        val docs = screen(app, backend)
        assertTrue("report.md" in docs && "notes.txt" !in docs, "only *.md files are listed")
        app.key(Key.Escape)
        assertNull(result, "Esc cancels")
    }

    @Test
    fun pathFieldWritesTheChoice() {
        val root = tree()
        val app = App("test", config = AppConfig())
        val backend = Offscreen.textBackend(90, 30)
        var picked: Path? = null
        val field = PathField(text = root.resolve("docs/notes.txt").toString()).apply { onPicked = { picked = it } }
        Offscreen.render(app, backend, Column().apply { add(field) })
        app.focus(field.textField)
        app.dispatch(KeyEvent(Key.Character, 'o'.code, ctrl = true)) // Ctrl+O opens the chooser
        assertTrue(app.dialogOpen)
        // it starts in the field's folder with notes.txt selected: pick report.md instead
        app.key(Key.Down)
        app.key(Key.Enter)
        assertFalse(app.dialogOpen)
        val expected = root.resolve("docs/report.md").toRealPath()
        assertEquals(expected, Path.of(field.text).toRealPath())
        assertEquals(expected, picked?.toRealPath())
        assertEquals(field.textField, app.focusedWidget, "focus returns to the field")
    }
}
