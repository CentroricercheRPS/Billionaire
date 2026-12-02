package dev.billionaire.core

/**
 * A point light hovering above the screen. Elevated widgets (buttons, panels, dialogs) cast shadows away
 * from it — longer and softer the farther they are — and 3D shading is oriented towards it.
 *
 * Distances are in cell heights. With [followPointer] the light sits above the mouse pointer; otherwise
 * (and before the first mouse event) it is at [position], given as fractions of the screen size.
 */
data class Lighting(
    /** Height of the light above the screen: lower means longer shadows. */
    val height: Double = 10.0,
    /** Opacity of the darkest part of a shadow, 0..1. */
    val strength: Double = 0.42,
    /** Longest shadow offset. */
    val maxOffset: Double = 1.1,
    val followPointer: Boolean = true,
    val position: Pair<Double, Double> = 0.25 to -0.3,
    /** Minimum time between two re-renders caused by the light moving (limits terminal traffic). */
    val updateIntervalMs: Long = 40,
)

/**
 * Colors and fonts shared by both renderers. The kitty (graphics) renderer uses the full palette with
 * gradients and anti-aliased fonts; the text renderer maps the same colors through Mordant, which
 * downsamples them to what the terminal supports (truecolor, 256 or 16 colors).
 *
 * [bevel] draws widgets with 3D relief (raised buttons and panels, sunken fields) and [lighting] adds a
 * light source with dynamic cast shadows; both are honored by both renderers.
 */
data class Theme(
    val name: String,
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val border: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val button: Color,
    val buttonHover: Color,
    val buttonPressed: Color,
    val selection: Color,
    val selectionInactive: Color,
    val hover: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val scrollTrack: Color,
    val scrollThumb: Color,
    val scrollThumbHover: Color,
    val shadow: Color = Color.BLACK,
    /** Preferred proportional font families for the graphics renderer (first available wins). */
    val uiFonts: List<String> = DEFAULT_UI_FONTS,
    /** Preferred monospaced font families for the graphics renderer (first available wins). */
    val monoFonts: List<String> = DEFAULT_MONO_FONTS,
    /** 3D relief: raised buttons/panels and sunken fields, lit from the light source. */
    val bevel: Boolean = false,
    /** A light source casting dynamic shadows; null keeps the flat look. */
    val lighting: Lighting? = null,
) {
    companion object {
        /** Every built-in theme, e.g. to let the user pick one. */
        fun builtIns(): List<Theme> = listOf(dark(), light(), gold())

        /** Black and gold, with 3D widgets lit by a light that follows the mouse pointer. */
        fun gold() = Theme(
            name = "Gold",
            dark = true,
            background = Color.hex("#120e07"),
            surface = Color.hex("#231a0d"),
            surfaceAlt = Color.hex("#2d2212"),
            border = Color.hex("#6e5526"),
            text = Color.hex("#f7e8c4"),
            textMuted = Color.hex("#b49d6c"),
            accent = Color.hex("#e7b52c"),
            onAccent = Color.hex("#231703"),
            button = Color.hex("#7c5d1f"),
            buttonHover = Color.hex("#93702a"),
            buttonPressed = Color.hex("#5e4515"),
            selection = Color.hex("#6e5420"),
            selectionInactive = Color.hex("#4a391a"),
            hover = Color.hex("#3a2d17"),
            success = Color.hex("#a9d36a"),
            warning = Color.hex("#f29d38"),
            error = Color.hex("#d9534a"),
            scrollTrack = Color.hex("#2a2013"),
            scrollThumb = Color.hex("#8a6a2c"),
            scrollThumbHover = Color.hex("#b78f3e"),
            bevel = true,
            lighting = Lighting(),
        )

        val DEFAULT_UI_FONTS = listOf(
            "Inter", "Segoe UI", "SF Pro Text", "Helvetica Neue", "Cantarell", "Ubuntu",
            "Noto Sans", "DejaVu Sans", "Liberation Sans", "Arial",
        )
        val DEFAULT_MONO_FONTS = listOf(
            "JetBrains Mono", "Cascadia Mono", "Cascadia Code", "Fira Code", "SF Mono", "Menlo",
            "Consolas", "DejaVu Sans Mono", "Ubuntu Mono", "Noto Sans Mono", "Liberation Mono",
        )

        fun dark() = Theme(
            name = "Midnight",
            dark = true,
            background = Color.hex("#14151d"),
            surface = Color.hex("#1d1f2b"),
            surfaceAlt = Color.hex("#252837"),
            border = Color.hex("#3b3f57"),
            text = Color.hex("#e6e8f2"),
            textMuted = Color.hex("#8c91aa"),
            accent = Color.hex("#7c9cff"),
            onAccent = Color.hex("#0e1120"),
            button = Color.hex("#30344a"),
            buttonHover = Color.hex("#3c4160"),
            buttonPressed = Color.hex("#262a3c"),
            selection = Color.hex("#34467e"),
            selectionInactive = Color.hex("#2b3250"),
            hover = Color.hex("#2a2d40"),
            success = Color.hex("#8bd17c"),
            warning = Color.hex("#e8c170"),
            error = Color.hex("#f2798a"),
            scrollTrack = Color.hex("#202331"),
            scrollThumb = Color.hex("#4b5070"),
            scrollThumbHover = Color.hex("#6b7198"),
        )

        fun light() = Theme(
            name = "Daylight",
            dark = false,
            background = Color.hex("#e9ecf3"),
            surface = Color.hex("#ffffff"),
            surfaceAlt = Color.hex("#f5f6fa"),
            border = Color.hex("#c5cada"),
            text = Color.hex("#1c2030"),
            textMuted = Color.hex("#666d84"),
            accent = Color.hex("#3d6df2"),
            onAccent = Color.hex("#ffffff"),
            button = Color.hex("#e2e5ef"),
            buttonHover = Color.hex("#d5d9e8"),
            buttonPressed = Color.hex("#c6cbdc"),
            selection = Color.hex("#c4d3ff"),
            selectionInactive = Color.hex("#dce2f2"),
            hover = Color.hex("#edf0f8"),
            success = Color.hex("#2f9e44"),
            warning = Color.hex("#b7791f"),
            error = Color.hex("#d6336c"),
            scrollTrack = Color.hex("#eceef4"),
            scrollThumb = Color.hex("#b6bccf"),
            scrollThumbHover = Color.hex("#959cb5"),
        )
    }
}
