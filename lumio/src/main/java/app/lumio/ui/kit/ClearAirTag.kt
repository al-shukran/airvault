package app.lumio.ui.kit

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The text style of a [ClearAirTag]: capitals in the mono face, semibold and a little wide. */
internal val CLEAR_AIR_TAG_STYLE: TextStyle = ClearAirType.address.copy(fontSize = 10.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.06.em)

/** The width a [ClearAirTag] adds to its text: its side padding and its border. */
internal val CLEAR_AIR_TAG_INSET = 12.dp

/**
 * A status word beside a title, such as ACTIVE: capitals in the mono face, in the spark's text colour, inside a hairline border at least 18 dp tall. It
 * grows with large text, so its word is never cut.
 */
@Composable
fun ClearAirTag(text: String, modifier: Modifier = Modifier) {
    val color = LocalClearAirPalette.current.sparkText
    Box(
        modifier = modifier.heightIn(min = 18.dp).border(1.dp, color, RoundedCornerShape(6.dp)).padding(horizontal = CLEAR_AIR_TAG_INSET / 2),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = CLEAR_AIR_TAG_STYLE, color = color, maxLines = 1)
    }
}
