package app.lumio.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The corner radius of a note, the proposal's 14 dp. */
private val NOTE_CORNER = 14.dp

/**
 * An inline note: a line of fact on the raised layer with an info mark, under a row or inside a group. It says what did not happen and what happens
 * next, and it never blocks the page around it. It sits inside the page gutter. A frame that sets the text in a full line box passes it as [textStyle].
 */
@Composable
fun ClearAirNote(text: String, modifier: Modifier = Modifier, textStyle: TextStyle = NOTE_TEXT, vertical: Dp = ClearAirSpacing.sm) {
    NoteCard(glyph = ClearAirGlyph.INFO, text = text, modifier = modifier.padding(horizontal = ClearAirSpacing.gutter), textStyle = textStyle, vertical = vertical)
}

/** The text of a note: the body face at 13 on 18, regular. */
private val NOTE_TEXT = ClearAirType.label.copy(fontWeight = FontWeight.Normal)

/**
 * An alert note: the same card with an alert mark, for something the owner must read before acting, such as the networks an address accepts. It is
 * text only and never blocks an action. The caller sets its page gutter.
 */
@Composable
fun ClearAirAlertNote(text: String, modifier: Modifier = Modifier) {
    NoteCard(glyph = ClearAirGlyph.ALERT, text = text, modifier = modifier)
}

/** The note card itself, with no page gutter: for a note that sits inside a column the caller already padded. */
@Composable
internal fun NoteCard(glyph: ClearAirGlyph, text: String, modifier: Modifier, textStyle: TextStyle = NOTE_TEXT, vertical: Dp = ClearAirSpacing.sm, shown: AnnotatedString = AnnotatedString(text)) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(NOTE_CORNER))
            .background(palette.raised)
            .padding(horizontal = 14.dp, vertical = vertical),
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirIcon(glyph = glyph, color = palette.ink2, size = 18.dp, modifier = Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            text = shown,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = textStyle,
            color = palette.ink,
        )
    }
}