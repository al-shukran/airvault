package app.lumio.ui.kit

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Says [text] once to a screen reader when content a toggle reveals appears (#4195). It draws nothing. It goes in a Box over the toggle, never around
 * the revealed content: a live region around a field or a balance speaks again on every keystroke and refresh. It is 1 dp because a screen reader
 * drops a node with no size.
 */
@Composable
internal fun RevealAnnouncement(text: String) {
    Spacer(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = text
        },
    )
}
