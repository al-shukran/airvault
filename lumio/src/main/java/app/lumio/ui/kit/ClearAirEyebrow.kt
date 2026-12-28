package app.lumio.ui.kit

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/**
 * An eyebrow: the small capitals that name a group of rows. Eyebrows are all caps by design, so [text] is set in capitals here, but for a mint address or a whole address in groups, which keeps its case. [spans] styles parts of the capitalised text. [top] and [bottom]
 * are its space above and below, which a panel's sections set to their own mock values. A [maxLines] of 1 keeps it on one line. [color] is ink2 unless a
 * frame sets another, such as the caution colour of a list of changes.
 */
@Composable
fun ClearAirEyebrow(
    text: String,
    modifier: Modifier = Modifier,
    top: Dp = 18.dp,
    bottom: Dp = ClearAirSpacing.xxs,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    color: Color = LocalClearAirPalette.current.ink2,
    spans: (shown: String) -> AnnotatedString = { AnnotatedString(it) },
) {
    val shown = uppercaseKeepingMints(text)
    Text(
        text = spans(shown),
        modifier = modifier.padding(top = top, bottom = bottom).spokenMint(shown),
        style = ClearAirType.eyebrow,
        color = color,
        textAlign = textAlign,
        maxLines = maxLines,
    )
}

/**
 * An eyebrow with a [total] at the end of its line, such as a group heading "ALGORAND APP · 2" with its value. The eyebrow never wraps: when the label and the total do
 * not fit on one line, the total moves under the label, aligned to the start. A null [total] is left out. With [plainTotal] the total is one plain run in ink2, not an amount with its currency mark raised. The label's numbers stay on their words.
 * [incomplete] puts [INCOMPLETE] under a total that may be less than the coins held, aligned with it.
 */
@Composable
fun ClearAirEyebrowTotal(
    text: String,
    total: String?,
    totalHidden: Boolean,
    totalStyle: TextStyle,
    modifier: Modifier = Modifier,
    top: Dp = 18.dp,
    totalTop: Dp = 0.dp,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    plainTotal: Boolean = false,
    incomplete: Boolean = false,
) {
    val measurer = rememberTextMeasurer()
    val gapPx = with(LocalDensity.current) { ClearAirSpacing.sm.roundToPx() }
    val shown = keepNumbersWithWords(text)
    val labelPx = measurer.lineWidth(uppercaseKeepingMints(shown), ClearAirType.eyebrow)
    val marked = incomplete && total != null
    val markPx = if (marked) measurer.lineWidth(INCOMPLETE, IncompleteStyle) else 0
    val totalPx = total?.let { maxOf(measurer.lineWidth(if (totalHidden) HIDDEN_AMOUNT else it, totalStyle), markPx) } ?: 0
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val rowPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        if (total == null || labelPx + gapPx + totalPx <= rowPx) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = verticalAlignment) {
                ClearAirEyebrow(text = shown, modifier = Modifier.weight(1f), top = top, maxLines = 1)
                if (total != null) {
                    Column(modifier = Modifier.padding(top = totalTop), horizontalAlignment = Alignment.End) {
                        EyebrowTotal(total, totalHidden, totalStyle, plainTotal, Modifier)
                        if (marked) ClearAirIncomplete(textAlign = TextAlign.End)
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                ClearAirEyebrow(text = shown, top = top, maxLines = 1)
                Column(modifier = Modifier.padding(top = totalTop)) {
                    EyebrowTotal(total, totalHidden, totalStyle, plainTotal, Modifier)
                    if (marked) ClearAirIncomplete()
                }
            }
        }
    }
}

/** The total of [ClearAirEyebrowTotal]: an amount, or with [plain] one run in ink2, with the same hidden mask and spoken amount. */
@Composable
private fun EyebrowTotal(total: String, hidden: Boolean, style: TextStyle, plain: Boolean, modifier: Modifier) {
    if (!plain) {
        ClearAirAmount(text = total, hidden = hidden, style = style, modifier = modifier)
        return
    }
    Text(
        text = if (hidden) HIDDEN_AMOUNT else total,
        modifier = if (hidden) modifier else modifier.spokenMint(total),
        style = style,
        color = LocalClearAirPalette.current.ink2,
        maxLines = 1,
    )
}
