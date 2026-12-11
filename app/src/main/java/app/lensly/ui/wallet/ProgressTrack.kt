package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LocalLenslyClearPalette

/**
 * Thin progress bar: a white fill over a surface track. [fraction] is clamped to 0..1. Under LenslyClearTheme it is a 3 dp bar with 2 dp
 * corners: the ink fill over the hairline track.
 */
@Composable
internal fun ProgressTrack(fraction: Float, modifier: Modifier = Modifier) {
    val clear = LocalLenslyClearPalette.current
    val shape = if (clear != null) RoundedCornerShape(2.dp) else CircleShape
    val thickness = if (clear != null) 3.dp else 4.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(thickness)
            .background(clear?.hairline ?: MaterialTheme.colorScheme.surfaceVariant, shape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(thickness)
                .background(MaterialTheme.colorScheme.onSurface, shape),
        )
    }
}
