package dev.billionaire.widgets

import dev.billionaire.App
import dev.billionaire.core.Align
import dev.billionaire.core.Insets
import dev.billionaire.core.TextUtil
import dev.billionaire.render.ButtonVariant
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.math.max
import kotlin.math.min

/** What a [FileChooser] selects. */
enum class PathMode { File, Directory }

/**
 * Modal dialog to pick a file or a folder.
 *
 * Keyboard: arrows / type-ahead in the list, Enter opens a folder or picks a file, Backspace goes to the
 * parent folder, Tab reaches the name field (where a name, a relative or an absolute path can be typed,
 * `~` included), Esc cancels. Mouse: click to select, double-click to open.
 *
 * Above the filesystem roots (`..` on `/` or `C:\`) the list shows every root, so other drives can be
 * reached on Windows. [onResult] receives the chosen absolute path, or null when cancelled.
 */
class FileChooser(
    title: String,
    val mode: PathMode = PathMode.File,
    start: Path? = null,
    /** File extensions to show (without dot, case-insensitive); empty shows every file. */
    val extensions: List<String> = emptyList(),
    /** When false (File mode only) a name that does not exist yet is accepted, as in a "save" dialog. */
    val mustExist: Boolean = true,
    dialogWidth: Int = 72,
    listHeight: Int = 14,
    private val onResult: (Path?) -> Unit,
) : Dialog(title) {
    private class Entry(val path: Path?, val label: String, val isDir: Boolean, val isParent: Boolean = false)

    /** The folder being shown; null shows the filesystem roots. */
    var directory: Path? = null
        private set

    private val textWidth = max(10, dialogWidth - 6)
    private val location = Label("", LabelStyle.Muted)
    private val list = ListView<Entry>(emptyList()) { it.label }
    private val name = TextField(placeholder = if (mode == PathMode.File) "File name or path" else "Folder name or path")
    private val error = Label("", LabelStyle.Error)
    private val showHidden = CheckBox("Show &hidden", false) { navigate(directory, keepSelection = true) }
    private var result: Path? = null

    init {
        width = Dim.Fixed(dialogWidth)
        spacing = 0
        add(location)
        list.height = Dim.Fixed(listHeight)
        list.title = if (extensions.isEmpty()) null else extensions.joinToString(", ") { "*.$it" }
        add(list)
        // `also` (not `apply`): the DSL marker forbids reaching this dialog's members from a Row receiver
        add(
            Row().also { row ->
                row.spacing = 1
                row.crossAlign = Align.Center
                row.add(Label(if (mode == PathMode.File) "File" else "Folder", LabelStyle.Muted).also { it.width = Dim.Fixed(6) })
                row.add(name)
            },
        )
        add(error)
        add(
            Row().also { row ->
                row.spacing = 1
                row.crossAlign = Align.Center
                row.add(showHidden)
                row.add(Spacer())
                row.add(Button("&Cancel") { close() })
                row.add(Button(if (mode == PathMode.File) "&Open" else "&Select", ButtonVariant.Primary) { submit() })
            },
        )
        list.onActivate = { _, e -> activate(e) }
        list.onSelect = { _, e ->
            error.text = ""
            if (!e.isDir && mode == PathMode.File) name.text = e.label
        }
        name.onSubmit = { submit() }
        bind("Backspace") { goUp() }
        onClose = { onResult(result) }

        val initial = start?.let { resolveStart(it) }
        val startDir = initial?.first ?: Paths.get("").toAbsolutePath()
        navigate(startDir, select = initial?.second)
        if (initial?.second != null && mode == PathMode.File) name.text = initial.second!!
    }

    /** For an existing file: its folder and its name; for a folder: the folder; otherwise the nearest existing ancestor. */
    private fun resolveStart(p: Path): Pair<Path, String?> {
        val abs = p.toAbsolutePath().normalize()
        if (Files.isDirectory(abs)) return abs to null
        if (Files.isRegularFile(abs)) return (abs.parent ?: abs) to abs.fileName?.toString()
        var cur: Path? = abs.parent
        while (cur != null && !Files.isDirectory(cur)) cur = cur.parent
        return (cur ?: Paths.get("").toAbsolutePath()) to null
    }

    private fun entries(dir: Path?): List<Entry> {
        if (dir == null) return FileSystems.getDefault().rootDirectories.map { Entry(it, it.toString(), true) }
        val dirs = ArrayList<Entry>()
        val files = ArrayList<Entry>()
        Files.newDirectoryStream(dir).use { stream ->
            for (p in stream) {
                val fileName = p.fileName?.toString() ?: continue
                val hidden = fileName.startsWith(".") || runCatching { Files.isHidden(p) }.getOrDefault(false)
                if (hidden && !showHidden.checked) continue
                if (Files.isDirectory(p)) {
                    dirs += Entry(p, "$fileName/", true)
                } else if (mode == PathMode.File && matches(fileName)) {
                    files += Entry(p, fileName, false)
                }
            }
        }
        val byName = compareBy<Entry> { it.label.lowercase() }
        return listOf(Entry(dir.parent, "../", true, isParent = true)) + dirs.sortedWith(byName) + files.sortedWith(byName)
    }

    private fun matches(fileName: String): Boolean =
        extensions.isEmpty() || extensions.any { fileName.endsWith(".$it", ignoreCase = true) }

    private fun navigate(dir: Path?, select: String? = null, keepSelection: Boolean = false) {
        val previous = list.selectedItem?.label
        val items = try {
            entries(dir)
        } catch (e: IOException) {
            error.text = "Cannot open ${dir ?: "this location"}: ${e.javaClass.simpleName}"
            return
        } catch (e: SecurityException) {
            error.text = "Access denied: $dir"
            return
        }
        directory = dir
        error.text = ""
        location.text = leftTruncate(dir?.toString() ?: "All drives", textWidth)
        val wanted = select ?: if (keepSelection) previous else null
        val index = items.indexOfFirst { it.label == wanted || it.label == "$wanted/" }.let { if (it < 0) 0 else it }
        list.reset(items, index)
    }

    private fun goUp() {
        val dir = directory ?: return
        navigate(dir.parent, select = dir.fileName?.toString() ?: dir.toString())
    }

    private fun activate(e: Entry) {
        when {
            e.isParent -> goUp()
            e.isDir -> navigate(e.path)
            else -> accept(e.path!!)
        }
    }

    /** Select / Open button and Enter in the name field. */
    private fun submit() {
        val typed = name.text.trim()
        if (typed.isEmpty()) {
            val sel = list.selectedItem
            when {
                mode == PathMode.Directory && sel != null && sel.isDir && !sel.isParent && sel.path != null -> accept(sel.path)
                mode == PathMode.Directory -> directory?.let { accept(it) } ?: run { error.text = "Choose a folder" }
                sel != null && !sel.isDir -> accept(sel.path!!)
                sel != null -> activate(sel)
                else -> error.text = "Choose a file"
            }
            return
        }
        val p = try {
            resolveTyped(typed)
        } catch (e: InvalidPathException) {
            error.text = "Invalid path: $typed"
            return
        }
        when {
            Files.isDirectory(p) && mode == PathMode.Directory -> accept(p)
            Files.isDirectory(p) -> {
                name.text = ""
                navigate(p)
            }
            Files.exists(p) && mode == PathMode.Directory -> error.text = "Not a folder: $typed"
            Files.exists(p) || (!mustExist && mode == PathMode.File && p.parent?.let { Files.isDirectory(it) } == true) -> accept(p)
            else -> error.text = "Not found: $typed"
        }
    }

    private fun resolveTyped(typed: String): Path {
        val home = System.getProperty("user.home")
        val expanded = when {
            typed == "~" -> home
            typed.startsWith("~/") || typed.startsWith("~\\") -> home + typed.substring(1)
            else -> typed
        }
        val p = Paths.get(expanded)
        val base = directory ?: Paths.get("").toAbsolutePath()
        return (if (p.isAbsolute) p else base.resolve(p)).normalize()
    }

    private fun accept(p: Path) {
        result = p.toAbsolutePath().normalize()
        close()
    }

    private fun leftTruncate(s: String, maxWidth: Int): String {
        if (TextUtil.width(s) <= maxWidth) return s
        var i = 0
        while (i < s.length && TextUtil.width(s, i, s.length) > maxWidth - 1) i = TextUtil.nextIndex(s, i)
        return "…" + s.substring(i)
    }
}

/**
 * Shows a [FileChooser] sized for the current terminal. [onResult] gets the chosen path or null.
 */
fun App.choosePath(
    title: String = "Open",
    mode: PathMode = PathMode.File,
    start: Path? = null,
    extensions: List<String> = emptyList(),
    mustExist: Boolean = true,
    onResult: (Path?) -> Unit,
) {
    val cols = if (isBackendReady) backend.cols else 80
    val rows = if (isBackendReady) backend.rows else 24
    val width = min(76, max(30, cols - 4))
    // dialog chrome: border 2 + padding 1 + location 1 + name row 3 + error 1 + buttons 3
    val listHeight = (rows - 2 - 11).coerceIn(3, 16)
    showDialog(FileChooser(title, mode, start, extensions, mustExist, width, listHeight, onResult))
}

/**
 * Opens a [FileChooser] starting from the path in this field and writes the chosen path back
 * (which also calls [TextField.onChange]). [onPicked] is called after a successful choice.
 */
fun TextField.browse(
    mode: PathMode = PathMode.File,
    title: String = if (mode == PathMode.File) "Choose a file" else "Choose a folder",
    extensions: List<String> = emptyList(),
    mustExist: Boolean = true,
    onPicked: (Path) -> Unit = {},
) {
    val app = attachedApp ?: return
    val start = text.trim().takeIf { it.isNotEmpty() }?.let { t ->
        val expanded = if (t == "~" || t.startsWith("~/") || t.startsWith("~\\")) System.getProperty("user.home") + t.substring(1) else t
        runCatching { Paths.get(expanded) }.getOrNull()
    }
    app.choosePath(title, mode, start, extensions, mustExist) { picked ->
        if (picked != null) {
            text = picked.toString()
            onPicked(picked)
        }
    }
}

/**
 * A [TextField] for a path with a "Browse…" button. Ctrl+O or F4 in the field opens the chooser too.
 */
class PathField(
    val mode: PathMode = PathMode.File,
    text: String = "",
    placeholder: String = "",
) : Row() {
    val textField = TextField(text, placeholder)
    val browseButton = Button("Browse…") { browse() }

    /** File extensions shown by the chooser (without dot); empty shows all files. */
    var extensions: List<String> = emptyList()

    /** When false, a file name that does not exist yet can be chosen (save dialogs). */
    var mustExist: Boolean = true
    var dialogTitle: String? = null

    /** Called after a path was picked in the chooser. */
    var onPicked: ((Path) -> Unit)? = null

    var text: String
        get() = textField.text
        set(value) {
            textField.text = value
        }

    /** The current text as a path (null when empty or not a valid path). */
    val path: Path? get() = text.trim().takeIf { it.isNotEmpty() }?.let { runCatching { Paths.get(it) }.getOrNull() }

    var compact: Boolean
        get() = textField.compact
        set(value) {
            textField.compact = value
            browseButton.compact = value
        }

    init {
        spacing = 1
        crossAlign = Align.Center
        margin = Insets.NONE
        add(textField)
        add(browseButton)
        textField.bind("Ctrl+O") { browse() }
        textField.bind("F4") { browse() }
    }

    fun browse() {
        val title = dialogTitle ?: if (mode == PathMode.File) "Choose a file" else "Choose a folder"
        textField.browse(mode, title, extensions, mustExist) { picked ->
            textField.requestFocus()
            onPicked?.invoke(picked)
        }
    }
}
