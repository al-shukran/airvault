package app.lensly.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.fullLine

/** A large headline for a screen. Text is shown in uppercase, and as written (title case) under LenslyClearTheme. */
@Composable
fun ScreenHeadline(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = if (LocalLenslyClearPalette.current != null) text else text.uppercase(),
        modifier = modifier.semantics { heading() },
        style = if (LocalLenslyClearPalette.current != null) MaterialTheme.typography.displayMedium.fullLine() else MaterialTheme.typography.displayMedium,
        color = MaterialTheme.colorScheme.onBackground,
    )
}
