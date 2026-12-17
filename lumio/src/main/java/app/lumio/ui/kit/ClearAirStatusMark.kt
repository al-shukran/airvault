package app.lumio.ui.kit

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The three states of a status. Each has a colour, a glyph and words, so colour is never the only signal. */
enum class ClearAirTone {
    /** Gains, confirmed and done: vault blue. */
    Settled,

    /** In transit, or waiting for you: the spark, as text. */
    Pending,

    /** Failed, or a loss: rose. */
    Failed,
}

/**
 * A status in words: a [glyph] (one of ▲ ▼ ✓ ◆ !) and the [text], set in the colour of its [tone]. A [text] longer than one line wraps, so a warning
 * is never cut (#2934).
 */
@Composable
fun ClearAirStatusMark(glyph: String, text: String, tone: ClearAirTone, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val color = when (tone) {
        ClearAirTone.Settled -> palette.vaultBlue
        ClearAirTone.Pending -> palette.sparkText
        ClearAirTone.Failed -> palette.rose
    }
    val line = "$glyph $text"
    // The "!" is a decorative mark (#4228): the spoken text is the words alone, with any mint read as spokenMint reads it; the drawn line stays matchable.
    // The other glyphs carry the status, so they are read with the words.
    val speech = if (glyph == "!") {
        Modifier.semantics { this[SemanticsProperties.Text] = listOf(spokenMintName(text) ?: AnnotatedString(text), AnnotatedString(line)) }
    } else {
        Modifier.spokenMint(line)
    }
    Text(
        text = line,
        modifier = modifier.then(speech).semantics { liveRegion = LiveRegionMode.Polite },
        style = ClearAirType.label,
        color = color,
    )
}
