# Billionaire — a rich terminal UI for Kotlin

A Kotlin library for terminal user interfaces whose **widgets are drawn as graphics** through the
[kitty graphics protocol](https://sw.kovidgoyal.net/kitty/graphics-protocol/), with full **mouse** and
**keyboard shortcut** support. When the terminal does not support the kitty protocol, the same interface
is drawn with characters using **Mordant + JLine**: application code does not change.

| Terminal with the kitty protocol (kitty, WezTerm, Ghostty) | Mordant + JLine fallback (any terminal) |
|---|---|
| ![kitty](docs/screenshots/kitty-0.png) | ![text](docs/screenshots/text-0.png) |
| ![editor](docs/screenshots/kitty-1.png) | ![image](docs/screenshots/text-3.png) |

More screenshots in [`docs/screenshots`](docs/screenshots) (modal dialog, list, light theme, file chooser).

## Features

- **Widgets**: `Label`, `Button` (`&` mnemonics), `TextField` (password mode, selection, clipboard),
  scrollable `TextArea` (an editor with mouse and keyboard selection, undo/redo, auto-indent, line numbers,
  mouse wheel, draggable scrollbar), `CheckBox`, `RadioGroup`, `Slider`, `ProgressBar`, `ListView`
  (type-ahead, double click), `TabView`, `ImageView`, clickable `StatusBar`, `Panel`, `Separator`,
  `Spacer`, modal dialogs (`showDialog`, `alert`, `confirm`), a file/folder chooser (`FileChooser`,
  `PathField`).
- **Layout**: `Column` / `Row` / `Panel` with `Auto`, `Fixed(n)` or `Fill(weight)` sizes, `padding`,
  `spacing` and alignment; a Kotlin DSL to build the widget tree.
- **Mouse**: click, double/triple click, drag with capture, wheel, hover. With kitty the pointer position
  has pixel precision (SGR-Pixels mode 1016), so sliders and scrollbars move smoothly.
- **Keyboard**: Tab / Shift+Tab focus traversal, global shortcuts (`app.shortcut("Ctrl+S") { … }`),
  per-widget bindings (`widget.bind("F5") { … }`), Alt+letter mnemonics, the kitty keyboard protocol
  (unambiguous Esc, Ctrl+Shift+…), bracketed paste, copy to the system clipboard through OSC 52.
- **Themes**: dark and light (`Theme.dark()`, `Theme.light()`), switchable at runtime.

## How it works

On startup `App` opens the terminal with JLine (raw mode, alternate screen) and queries it: kitty graphics
query (`a=q`), kitty keyboard protocol (`CSI ? u`), DECRQM for synchronized output (2026), in-band resize
(2048) and pixel mouse (1016), cell size in pixels (`CSI 16 t`) and terminal name (XTVERSION). The last
query is Primary Device Attributes, which every terminal answers: when that reply arrives, every
unanswered question means "not supported", so there is no needless waiting.

- **Kitty backend** (`render/pixel`): the screen is a headless Java2D frame buffer of
  `columns × cell width` pixels. Widgets are drawn with anti-aliased shapes, gradients, shadows and real
  fonts (a proportional font for the UI, a monospaced font scaled exactly onto the cell grid for editable
  text). The frame buffer is split into 16×4-cell tiles and **only changed tiles are sent** (zlib
  compressed RGB, base64, 4096-byte chunks, `a=T` with a stable id so the image is replaced in place),
  inside a *synchronized update* to avoid tearing. A widget that changes repaints only its own area.
- **Text backend** (`render/text`): the same widgets are drawn into a cell buffer (box drawing, half and
  1/8 blocks for smooth scrollbars and progress bars, images as `▀` half blocks). Each frame writes only
  the cells that changed, styled by **Mordant**, which adapts the theme colors to the terminal
  (truecolor, 256 or 16 colors). Input, raw mode and sizing go through **JLine**.

The kitty backend is picked automatically when the terminal answers `OK` to the graphics query (and the
program is not running inside tmux); otherwise the text fallback is used.

## Requirements

- **Build**: Gradle 9.8 (wrapper included) needs a **JDK 17+** to run.
- **Runtime**: **Java 11+** (the code is compiled for Java 11).

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\corretto-23.0.2"   # any JDK 17+
.\gradlew.bat build
```

## Running the demo

A TUI must be started directly in a terminal: `gradlew run` and IDE consoles are not TTYs.

```powershell
.\gradlew.bat :demo:installDist
.\demo\build\install\billionaire-demo\bin\billionaire-demo.bat
```

On Linux/macOS: `demo/build/install/billionaire-demo/bin/billionaire-demo`. To try the graphics mode,
copy the fat jar to a machine with kitty, WezTerm or Ghostty (it also works over SSH):

```powershell
.\gradlew.bat :demo:shadowJar
java -jar demo\build\libs\billionaire-demo-all.jar
```

Demo options:

- `--diagnose`: prints the JLine terminal, the detected capabilities and the chosen renderer (useful to
  understand why you end up in text mode).
- `--snapshot <dir>`: saves every page as PNG with both renderers, without a terminal.

Minimal example: `java -cp demo\build\libs\billionaire-demo-all.jar dev.billionaire.demo.HelloKt`.

In the demo: Tab / Shift+Tab moves the focus, Alt+letter activates the underlined control, Alt+1…4 or
Ctrl+PgUp/PgDn switch pages, F1 help, F2 light/dark theme, Ctrl+S save, Esc closes dialogs, Ctrl+Q (or
Ctrl+C) quits. Everything also works with the mouse, status bar included.

## Configuration

| Environment variable | System property | Values |
|---|---|---|
| `BILLIONAIRE_BACKEND` | `billionaire.backend` | `auto` (default), `kitty`, `text` |
| `BILLIONAIRE_COLORS` | `billionaire.colors` | `truecolor`, `256`, `16`, `none` (default: detected by Mordant) |
| `BILLIONAIRE_MOUSE` | `billionaire.mouse` | `off` disables the mouse |
| `NO_COLOR` | | disables colors in the text fallback |

## Example

```kotlin
import dev.billionaire.*
import dev.billionaire.core.Insets
import dev.billionaire.render.ButtonVariant
import dev.billionaire.widgets.LabelStyle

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
```

API notes:

- Widget code runs on the UI thread; from other threads use `app.post { … }`. Timers:
  `app.schedule(ms) { … }`, `app.every(ms) { … }`.
- DSL builders are marked with `@DslMarker`: inside nested blocks, refer to an outer container with a
  label, for example `this@dialog.close()`.
- Custom widgets: extend `Widget` and draw with the `Painter` (primitives such as `fill`, `text`,
  `textLine`, `image`, plus semantic elements such as `button`, `panel`, `scrollbar`); the widget then
  works with both backends.
- File and folder selection:
  - `pathField(PathMode.File) { extensions = listOf("kt"); onPicked = { … } }` — a text field with a
    **Browse…** button; Ctrl+O or F4 in the field open the chooser too.
  - `textField.browse(PathMode.Directory)` adds the same helper to any `TextField`: the chooser starts
    from the path already typed and writes the choice back.
  - `app.choosePath(mode, start, extensions, mustExist = false) { path -> … }` opens the dialog directly
    (`mustExist = false` allows new file names, for "save as").
  - In the chooser: Enter opens a folder or picks a file, Backspace goes up (above `/` or `C:\` it lists
    every drive), Tab reaches the name field where a relative, absolute or `~` path can be typed,
    "Show hidden" includes dotfiles, Esc cancels.
- `dev.billionaire.testing.Offscreen` renders a UI without a terminal (tests, screenshots).

## Layout

```
billionaire/               the library
  core/                    geometry, colors, style, themes, events, KeyStroke, text measuring
  input/InputParser        keys, SGR/SGR-pixel/X10 mouse, kitty keyboard, paste, terminal replies
  terminal/                JLine session (raw mode, modes, restore) and capability probe
  render/Painter           drawing API shared by both backends
  render/pixel/            Java2D + kitty protocol (tiles, diff, zlib, chunks)
  render/text/             cell buffer + Mordant
  widgets/                 widgets and layouts
  App.kt, Dsl.kt           event loop, focus, dialogs, DSL
  testing/Offscreen        rendering without a terminal
demo/                      demo application
```

## Publishing

The [`Publish library`](.github/workflows/publish.yml) workflow builds, tests and publishes the library to
GitHub Packages as `dev.billionaire:billionaire`:

- push a tag such as `v0.2.0` to publish version `0.2.0`;
- or run the workflow by hand (Actions → Publish library → Run workflow), optionally with a version;
  without one it publishes `0.1.0-SNAPSHOT`.

To use it in another Gradle project (GitHub Packages requires a token with `read:packages` even for
reading):

```kotlin
repositories {
    mavenCentral()
    maven("https://maven.pkg.github.com/CentroricercheRPS/Billionaire") {
        credentials {
            username = providers.gradleProperty("gh_user").get()
            password = providers.gradleProperty("gh_token").get()
        }
    }
}

dependencies {
    implementation("dev.billionaire:billionaire:0.2.0")
}
```

Local builds use the version `0.1.0-SNAPSHOT`; `-PreleaseVersion=x.y.z` overrides it.

## Tests

`.\gradlew.bat test` runs 26 tests: input parser (legacy and kitty sequences, mouse, paste, replies),
the kitty protocol stream decoded and compared pixel by pixel with the frame buffer, partial repaint
identical to a full repaint on both backends, layout, TextArea editing, clicks and mnemonics, modal
dialogs, color downsampling, file chooser navigation and filters.

## Known limitations

- Graphics mode needs a terminal implementing the kitty protocol (kitty, WezTerm, Ghostty; Konsole only
  partially). Inside tmux/screen the text fallback is used.
- On Windows, consoles (conhost, Windows Terminal) do not support the kitty protocol: the library always
  uses the fallback there and sends no queries (unless `TERM_PROGRAM=WezTerm` or
  `BILLIONAIRE_BACKEND=kitty`).
- Graphics mode has been verified by rendering to PNG and decoding the generated protocol stream, not yet
  inside a real kitty window.
- No color emoji in graphics mode (a Java2D limitation); `TextArea` has no soft wrap.
