package app.lensly.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.labelCase

/**
 * Centred loading state: the dot-matrix progress row, with an optional [label] under it. Use it while a screen waits for
 * data. It has no timeout of its own. Under LenslyClearTheme the dots are the spark and the label sits beside them, as the approved 2026-12-11
 * frames draw it.
 */
@Composable
fun LoadingState(
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val clear = LocalLenslyClearPalette.current
    if (clear != null) {
        Row(
            modifier = modifier.fillMaxWidth().padding(vertical = LenslySpacing.lg),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DotProgress(description = "Loading", color = clear.spark, diameter = 5.dp, pitch = 9.dp)
            if (label != null) {
                Spacer(Modifier.width(LenslySpacing.xs))
                Text(text = label, style = ClearAirType.label, color = clear.ink2)
            }
        }
        return
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = LenslySpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
    ) {
        DotProgress(description = "Loading")
        if (label != null) {
            Text(
                text = labelCase(label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
