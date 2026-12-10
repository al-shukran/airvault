package app.lumio.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.lensly.ui.theme.ClearAirSpacing
import app.lumio.ui.kit.ClearAirNote
import app.lumio.ui.kit.ClearAirTextAction

/**
 * The content of a settings page whose read failed: [text] says that the page could not be read, and Retry reads it again. It sits inside the page's frame,
 * under the title and the back label.
 */
@Composable
internal fun ReadFailedContent(text: String, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.md)) {
        ClearAirNote(text = text)
        ClearAirTextAction(text = "Retry", onClick = onRetry, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
    }
}
