package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalUppercaseLabels

/**
 * Fully rounded text button on the surface-high fill, or the accent when [accent] is true. Its label is `onPrimary` on the accent fill,
 * so it is dark ink on the Lumen gold and white on the cover's red. It shrinks and dims while pressed and plays the key haptic. When
 * [enabled] is false it dims and ignores taps.
 *
 * Under LenslyClearTheme it is the capsule of the 2026-12-11 Lensly look: at least 52 dp high, the primary (ink) fill for [accent] and the
 * raised fill otherwise, and a disabled capsule is the raised fill with secondary text instead of a dimmed one. Its label wraps rather than clips.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    if (accent) Capsule(text, onClick, modifier, enabled, colors.primary, colors.onPrimary) else Capsule(text, onClick, modifier, enabled, colors.surfaceVariant, colors.onSurface)
}

/**
 * The red button of a destructive action: erase, delete a wallet, remove the duress password (Decision 2026-12-11). The refusal colour with the
 * sheet colour as its label under LenslyClearTheme, and the error colour elsewhere. Disabled, it is the plain disabled capsule.
 */
@Composable
fun DestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val clear = LocalLenslyClearPalette.current
    val colors = MaterialTheme.colorScheme
    Capsule(text, onClick, modifier, enabled, clear?.rose ?: colors.error, clear?.sheet ?: colors.onError)
}

@Composable
private fun Capsule(text: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, fill: Color, label: Color) {
    val clear = LocalLenslyClearPalette.current
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    // Under LenslyClearTheme a disabled capsule shows the raised fill and secondary text, so it is not dimmed as well.
    val off = clear?.takeIf { !enabled }
    Box(
        modifier = modifier
            .then(if (clear != null) Modifier.heightIn(min = 52.dp) else Modifier.height(56.dp))
            .pressFeedback(interaction, enabled = enabled || clear != null)
            .clip(LenslyPillShape)
            .background(off?.raised ?: fill)
            .tapHaptic(haptics, enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (clear != null) 24.dp else 28.dp, vertical = if (clear != null) 4.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (LocalUppercaseLabels.current) text.uppercase() else text,
            style = MaterialTheme.typography.labelLarge,
            color = off?.ink2 ?: label,
            textAlign = if (clear != null) TextAlign.Center else TextAlign.Unspecified,
        )
    }
}
