package app.lumio.ui.market

import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertTrue

/** Asserts that [layout] wraps and that each of its lines ends after a dot, a hyphen or a space, never inside a label. */
internal fun assertBreaksOnlyAfterHostMarks(layout: TextLayoutResult) {
    val shown = layout.layoutInput.text.text
    assertTrue("wraps", layout.lineCount > 1)
    repeat(layout.lineCount - 1) { line ->
        val before = shown.substring(0, layout.getLineEnd(line)).trimEnd('\u200B')
        assertTrue("a line ends at \"$before\"", before.last() in ".- ")
    }
}
