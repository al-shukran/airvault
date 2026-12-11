package app.lensly.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalLumenPalette

/** How far a pressed text action shrinks: the same 0.97 as the primary button. */
private const val PRESSED_TEXT_SCALE = 0.97f

/**
 * The one secondary action of a screen (control rule 1): a text button in the accent ink, with the size of a Material text button. Nothing else may
 * look like a button. It scales to 0.97 while pressed. Under LenslyClearTheme it is at least 48 dp high and takes the row title role.
 */
@Composable
fun LumioTextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val clear = LocalLenslyClearPalette.current != null
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = ButtonDefaults.MinWidth, minHeight = if (clear) 48.dp else ButtonDefaults.MinHeight)
            .lumioPress(scale = PRESSED_TEXT_SCALE, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(ButtonDefaults.TextButtonContentPadding),
            style = if (clear) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            color = if (enabled) LocalLumenPalette.current.accentInk else MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA),
            maxLines = 1,
        )
    }
}

/** The alpha of disabled content, as Material's text buttons draw it. */
private const val DISABLED_ALPHA = 0.38f
