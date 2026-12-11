package app.lensly.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.fullLine

/**
 * The hint chip of the Lensly Clear settings frames: a hairline edge, 32 dp high, the label role, as written. It draws the plain [PillChip]
 * outside LenslyClearTheme.
 */
@Composable
fun ClearHintChip(text: String, modifier: Modifier = Modifier) {
    val clear = LocalLenslyClearPalette.current
    if (clear == null) {
        PillChip(text = text, modifier = modifier)
        return
    }
    Box(
        modifier = modifier
            .heightIn(min = 32.dp)
            .border(1.dp, clear.hairline, RoundedCornerShape(percent = 50))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = ClearAirType.label.fullLine(), color = clear.ink)
    }
}
