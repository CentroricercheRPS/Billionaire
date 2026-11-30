package dev.billionaire.terminal

import dev.billionaire.core.CellSizeReply
import dev.billionaire.core.DeviceAttributesReply
import dev.billionaire.core.Event
import dev.billionaire.core.KittyGraphicsReply
import dev.billionaire.core.KittyKeyboardReply
import dev.billionaire.core.ModeReportReply
import dev.billionaire.core.TerminalReply
import dev.billionaire.core.TerminalVersionReply
import dev.billionaire.core.WindowPixelsReply
import dev.billionaire.input.InputParser
import org.jline.utils.NonBlockingReader

/** What the terminal told us it can do. */
data class Capabilities(
    val kittyGraphics: Boolean = false,
    val kittyKeyboard: Boolean = false,
    val synchronizedOutput: Boolean = false,
    val inBandResize: Boolean = false,
    val pixelMouse: Boolean = false,
    val cellWidthPx: Int = 0,
    val cellHeightPx: Int = 0,
    val terminalVersion: String? = null,
    /** False when no query was sent (e.g. legacy Windows console) or the terminal never answered. */
    val answered: Boolean = false,
)

/**
 * Sends a batch of queries and waits for the answers. The final query is Primary Device Attributes, which
 * every VT-compatible terminal answers: when its reply arrives, every unanswered query is unsupported.
 */
object CapabilityProbe {
    const val GRAPHICS_PROBE_ID = 31

    /** Queries for: kitty graphics, kitty keyboard, DECRQM 2026/2048/1016, cell size, window size, XTVERSION, DA1. */
    val QUERY: String = buildString {
        append("\u001b_Gi=$GRAPHICS_PROBE_ID,s=1,v=1,a=q,t=d,f=24;AAAA\u001b\\")
        append("\u001b[?u")
        append("\u001b[?2026\$p")
        append("\u001b[?2048\$p")
        append("\u001b[?1016\$p")
        append("\u001b[16t")
        append("\u001b[14t")
        append("\u001b[>0q")
        append("\u001b[c")
    }

    /**
     * Probes the terminal. Non-reply input received meanwhile (the user typing) is added to [leftover].
     */
    fun probe(
        session: TerminalSession,
        timeoutMs: Long = 1000,
        leftover: MutableList<Event> = ArrayList(),
    ): Capabilities {
        val replies = ArrayList<TerminalReply>()
        var done = false
        val parser = InputParser { ev ->
            if (ev is TerminalReply) {
                replies += ev
                if (ev is DeviceAttributesReply) done = true
            } else {
                leftover += ev
            }
        }
        session.write(QUERY)
        session.flush()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!done) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) break
            val c = session.reader.read(if (parser.isPending) minOf(remaining, 50L) else remaining)
            when {
                c >= 0 -> parser.feed(c.toChar())
                c == NonBlockingReader.READ_EXPIRED -> if (parser.isPending) parser.flushPending()
                else -> break // EOF
            }
        }
        return fromReplies(replies, session.columns, session.rows)
    }

    fun fromReplies(replies: List<TerminalReply>, cols: Int, rows: Int): Capabilities {
        val modes = replies.filterIsInstance<ModeReportReply>().associate { it.mode to it.supported }
        val cell = replies.filterIsInstance<CellSizeReply>().lastOrNull()
        val window = replies.filterIsInstance<WindowPixelsReply>().lastOrNull()
        var cw = cell?.widthPx ?: 0
        var ch = cell?.heightPx ?: 0
        if ((cw <= 0 || ch <= 0) && window != null && cols > 0 && rows > 0) {
            cw = window.widthPx / cols
            ch = window.heightPx / rows
        }
        return Capabilities(
            kittyGraphics = replies.any { it is KittyGraphicsReply && it.imageId == GRAPHICS_PROBE_ID && it.ok },
            kittyKeyboard = replies.any { it is KittyKeyboardReply },
            synchronizedOutput = modes[2026] == true,
            inBandResize = modes[2048] == true,
            pixelMouse = modes[1016] == true,
            cellWidthPx = cw.coerceAtLeast(0),
            cellHeightPx = ch.coerceAtLeast(0),
            terminalVersion = replies.filterIsInstance<TerminalVersionReply>().lastOrNull()?.text,
            answered = replies.any { it is DeviceAttributesReply },
        )
    }
}
