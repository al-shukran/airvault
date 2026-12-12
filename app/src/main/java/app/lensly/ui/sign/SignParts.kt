package app.lensly.ui.sign

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A sentence of explanation, such as a fee or amount note. It uses the sans body face, which reads better than the tracked label face. */
@Composable
internal fun NoteText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // The approved look sets each note 2 dp under the line above it.
        modifier = if (LocalClearReview.current) Modifier.padding(top = 2.dp) else Modifier,
    )
}
