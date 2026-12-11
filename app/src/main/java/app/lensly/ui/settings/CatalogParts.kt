package app.lensly.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.fullLine

/** The line under a catalog screen's title: what the list means. It sits 12 dp under the top bar. */
@Composable
internal fun CatalogIntro(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = ClearAirType.small.fullLine(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 12.dp),
    )
}

/** A small label over a fact, in the eyebrow face. It is set in capitals under LenslyClearTheme. */
@Composable
internal fun CatalogEyebrow(text: String, modifier: Modifier = Modifier) {
    Text(
        text = if (LocalLenslyClearPalette.current != null) text.uppercase() else text,
        style = ClearAirType.eyebrow.fullLine(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * A small tag beside a name. The Testnet tag is a box with 6 dp corners and the waiting-text colour. The others, such as "Chain 1" and "Proxy",
 * are a pill with a hairline edge.
 */
@Composable
internal fun CatalogTag(text: String, modifier: Modifier = Modifier, testnet: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    if (testnet) {
        Box(modifier = modifier.border(1.dp, colors.onTertiaryContainer, MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp)) {
            Text(text = text, style = ClearAirType.caption.fullLine(), color = colors.onTertiaryContainer)
        }
    } else {
        Box(modifier = modifier.border(1.dp, colors.outlineVariant, ClearAirCapsule).padding(horizontal = 10.dp, vertical = 2.dp)) {
            Text(text = text, style = ClearAirType.label.fullLine(), color = colors.onSurface)
        }
    }
}
