package app.lumio.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The minimum height of a status band, from the proposal. The band grows by whole lines when its text wraps (#2978). */
private val BAND_HEIGHT = 28.dp

/**
 * A status band under a top bar: [text] in small ink2 on the sunk fill, with no icon and no animation. The offline band uses it while there is no
 * network.
 */
@Composable
fun ClearAirStatusBand(text: String, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = BAND_HEIGHT).background(palette.raised).padding(horizontal = ClearAirSpacing.gutter),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = ClearAirType.body.copy(fontSize = 13.sp, lineHeight = 18.sp),
            color = palette.ink2,
        )
    }
}
