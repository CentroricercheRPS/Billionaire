# ktui — Terminal UI ricca per Kotlin

Libreria Kotlin per interfacce da terminale con **widget disegnati come grafica** tramite il
[protocollo grafico di kitty](https://sw.kovidgoyal.net/kitty/graphics-protocol/), con supporto completo di
**mouse** e **scorciatoie da tastiera**. Se il terminale non supporta il protocollo kitty, la stessa
interfaccia viene disegnata a caratteri con **Mordant + JLine**: il codice dell'applicazione non cambia.

| Terminale con protocollo kitty (kitty, WezTerm, Ghostty) | Fallback Mordant + JLine (qualsiasi terminale) |
|---|---|
| ![kitty](docs/screenshots/kitty-0.png) | ![testo](docs/screenshots/text-0.png) |
| ![editor](docs/screenshots/kitty-1.png) | ![immagine](docs/screenshots/text-3.png) |

Altri screenshot in [`docs/screenshots`](docs/screenshots) (dialogo modale, lista, tema chiaro).

## Caratteristiche

- **Widget**: `Label`, `Button` (mnemonici `&`), `TextField` (password, selezione, clipboard),
  `TextArea` scrollabile (editor con selezione da mouse e tastiera, undo/redo, auto-indent, numeri di riga,
  rotella, scrollbar trascinabile), `CheckBox`, `RadioGroup`, `Slider`, `ProgressBar`, `ListView`
  (ricerca digitando, doppio click), `TabView`, `ImageView`, `StatusBar` cliccabile, `Panel`, `Separator`,
  `Spacer`, dialoghi modali (`showDialog`, `alert`, `confirm`).
- **Layout**: `Column` / `Row` / `Panel` con dimensioni `Auto`, `Fixed(n)` o `Fill(peso)`, `padding`,
  `spacing`, allineamenti; DSL Kotlin per costruire l'albero dei widget.
- **Mouse**: click, doppio/triplo click, drag con cattura, rotella, hover. Con kitty la posizione è al
  pixel (modalità SGR-Pixels 1016): slider e scrollbar si muovono in modo fluido.
- **Tastiera**: Tab / Shift+Tab per il focus, scorciatoie globali (`app.shortcut("Ctrl+S") { … }`),
  binding per widget (`widget.bind("F5") { … }`), Alt+lettera per i mnemonici, protocollo tastiera kitty
  (Esc, Ctrl+Shift+… senza ambiguità), bracketed paste, copia nella clipboard di sistema via OSC 52.
- **Temi** scuro e chiaro (`Theme.dark()`, `Theme.light()`), cambiabili a runtime.

## Come funziona

All'avvio `App` apre il terminale con JLine (raw mode, schermo alternativo) e interroga il terminale:
query grafica kitty (`a=q`), protocollo tastiera kitty (`CSI ? u`), DECRQM per synchronized output (2026),
resize in-band (2048) e mouse al pixel (1016), dimensione della cella in pixel (`CSI 16 t`), nome del
terminale (XTVERSION). L'ultima query è Primary Device Attributes, a cui risponde ogni terminale: quando
arriva, ogni domanda rimasta senza risposta vale "non supportato" (nessuna attesa inutile).

- **Backend kitty** (`render/pixel`): lo schermo è un framebuffer Java2D (headless) grande
  `colonne × larghezza cella` pixel; i widget sono disegnati con forme anti-aliased, gradienti, ombre e font
  veri (proporzionale per l'interfaccia, monospazio scalato esattamente sulla griglia per il testo
  modificabile). Il framebuffer è diviso in tile da 16×4 celle e vengono trasmessi **solo i tile cambiati**
  (RGB compresso zlib, base64, chunk da 4096 byte, `a=T` con id stabile, così l'immagine viene sostituita
  sul posto), dentro un *synchronized update* per evitare tearing. Un widget che cambia ridisegna solo la
  propria area.
- **Backend testuale** (`render/text`): gli stessi widget sono disegnati in un buffer di celle (box drawing,
  mezzi blocchi e blocchi a 1/8 per scrollbar e progress bar fluide, immagini a mezzi blocchi `▀`). A ogni
  frame vengono scritte solo le celle cambiate, con gli stili generati da **Mordant**, che adatta i colori
  del tema al terminale (truecolor, 256 o 16 colori). Input, raw mode e dimensioni passano da **JLine**.

Il backend kitty viene scelto automaticamente quando il terminale risponde `OK` alla query grafica (e non
si è dentro tmux); altrimenti si usa il fallback.

## Requisiti

- **Build**: Gradle 9.8 (wrapper incluso) richiede un **JDK 17+** per girare.
- **Esecuzione**: **Java 11+** (il codice è compilato per Java 11).

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\corretto-23.0.2"   # un JDK 17+ qualsiasi
.\gradlew.bat build
```

## Avviare la demo

Un'app TUI va avviata direttamente in un terminale: `gradlew run` o la console di un IDE non sono un TTY.

```powershell
.\gradlew.bat :demo:installDist
.\demo\build\install\ktui-demo\bin\ktui-demo.bat
```

Su Linux/macOS: `demo/build/install/ktui-demo/bin/ktui-demo`. Per provare la modalità grafica basta
copiare il fat jar su una macchina con kitty, WezTerm o Ghostty (funziona anche via SSH):

```powershell
.\gradlew.bat :demo:shadowJar
java -jar demo\build\libs\ktui-demo-all.jar
```

Opzioni della demo:

- `--diagnose`: stampa terminale JLine, capacità rilevate e renderer scelto (utile per capire perché si è
  in modalità testo).
- `--snapshot <cartella>`: salva in PNG tutte le pagine con entrambi i renderer, senza terminale.

Esempio minimo: `java -cp demo\build\libs\ktui-demo-all.jar dev.ktui.demo.HelloKt`.

Nella demo: Tab / Shift+Tab sposta il focus, Alt+lettera attiva il controllo sottolineato, Alt+1…4 o
Ctrl+PgUp/PgDn cambiano pagina, F1 aiuto, F2 tema chiaro/scuro, Ctrl+S salva, Esc chiude i dialoghi,
Ctrl+Q (o Ctrl+C) esce. Tutto è utilizzabile anche col mouse, barra di stato compresa.

## Configurazione

| Variabile d'ambiente | Proprietà di sistema | Valori |
|---|---|---|
| `KTUI_BACKEND` | `ktui.backend` | `auto` (default), `kitty`, `text` |
| `KTUI_COLORS` | `ktui.colors` | `truecolor`, `256`, `16`, `none` (default: rilevato da Mordant) |
| `KTUI_MOUSE` | `ktui.mouse` | `off` per disattivare il mouse |
| `NO_COLOR` | | disattiva i colori nel fallback |

## Esempio

```kotlin
import dev.ktui.*
import dev.ktui.core.Insets
import dev.ktui.render.ButtonVariant
import dev.ktui.widgets.LabelStyle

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
```

Note sull'API:

- Il codice dei widget gira sul thread della UI; da altri thread usa `app.post { … }`. Timer:
  `app.schedule(ms) { … }`, `app.every(ms) { … }`.
- I builder del DSL sono marcati `@DslMarker`: dentro blocchi annidati, per riferirsi a un contenitore
  esterno serve un'etichetta, ad esempio `this@dialog.close()`.
- Widget personalizzati: estendi `Widget` e disegna con il `Painter` (primitive come `fill`, `text`,
  `textLine`, `image` più elementi semantici come `button`, `panel`, `scrollbar`); il widget funziona
  così con entrambi i backend.
- `dev.ktui.testing.Offscreen` renderizza un'interfaccia senza terminale (test, screenshot).

## Struttura

```
ktui/                      libreria
  core/                    geometria, colori, stile, temi, eventi, KeyStroke, misure del testo
  input/InputParser        tasti, mouse SGR/SGR-pixel/X10, tastiera kitty, paste, risposte del terminale
  terminal/                sessione JLine (raw mode, modalità, ripristino) e probe delle capacità
  render/Painter           API di disegno comune ai due backend
  render/pixel/            Java2D + protocollo kitty (tile, diff, zlib, chunk)
  render/text/             buffer di celle + Mordant
  widgets/                 widget e layout
  App.kt, Dsl.kt           event loop, focus, dialoghi, DSL
  testing/Offscreen        rendering senza terminale
demo/                      applicazione dimostrativa
```

## Test

`.\gradlew.bat test` esegue 22 test: parser dell'input (sequenze legacy, kitty, mouse, paste, risposte),
flusso del protocollo kitty decodificato e confrontato pixel per pixel con il framebuffer, ridisegno
parziale identico a quello completo su entrambi i backend, layout, editing della TextArea, click e
mnemonici, modalità dei dialoghi, downsampling dei colori.

## Limiti noti

- La modalità grafica richiede un terminale che implementi il protocollo kitty (kitty, WezTerm, Ghostty;
  Konsole solo in parte). Dentro tmux/screen si usa il fallback testuale.
- Su Windows le console (conhost, Windows Terminal) non supportano il protocollo kitty: lì la libreria usa
  sempre il fallback e non invia query (a meno di `TERM_PROGRAM=WezTerm` o `KTUI_BACKEND=kitty`).
- La modalità grafica è stata verificata renderizzando in PNG e decodificando il flusso del protocollo
  generato, non ancora dentro una finestra kitty reale.
- Niente emoji a colori nella modalità grafica (limite di Java2D); la `TextArea` non fa a capo automatico.
