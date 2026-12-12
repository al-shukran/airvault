package app.lumio.ui.kit

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The word drawn under a figure that includes a Bitcoin total which may be less than the coins held, as the wallet's account row says (#3782, #3791). */
internal const val INCOMPLETE = "Incomplete"

/** The style of that word, and of a row's change: JetBrains Mono Regular 12 sp, a little tight. */
internal val IncompleteStyle: TextStyle = ClearAirType.time.copy(fontWeight = FontWeight.Normal, letterSpacing = (-0.02).em).inLineBox()

/** [INCOMPLETE] on its own line, in the secondary colour, under the figure it qualifies. */
@Composable
internal fun ClearAirIncomplete(modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Start) {
    Text(INCOMPLETE, modifier, style = IncompleteStyle, color = LocalClearAirPalette.current.ink2, textAlign = textAlign)
}
