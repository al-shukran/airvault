package app.lensly.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.theme.LocalUppercaseLabels
import app.lensly.ui.theme.fullLine

/**
 * Small, non-interactive outline chip with a fully rounded shape. Under LenslyClearTheme it is the hint chip of the 2026-12-11 look: a hairline
 * edge, 32 dp high, the label role.
 */
@Composable
fun PillChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(percent = 50)
    val clear = LocalLenslyClearPalette.current
    if (clear != null) {
        Box(
            modifier = modifier
                .heightIn(min = 32.dp)
                .border(1.dp, clear.hairline, shape)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, style = ClearAirType.label.fullLine(), color = clear.ink)
        }
        return
    }
    Box(
        modifier = modifier
            .border(1.dp, LocalLumenPalette.current.chipEdge, shape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = if (LocalUppercaseLabels.current) text.uppercase() else text,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurface,
        )
    }
}
