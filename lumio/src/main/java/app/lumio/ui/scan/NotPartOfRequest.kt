package app.lumio.ui.scan

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.pair.RefusalCard

/** What a scan says when the camera reads a code that is not part of the animated code being read (issue #3695). */
const val NOT_PART_TEXT = "That code is not part of this request."

/** The button under [NOT_PART_TEXT]: it starts the scan again on the same page. */
const val START_SCAN_AGAIN = "Start Scan Again"

/**
 * The refusal card that says a scanned code is not part of this request, and Start Scan Again under it, 8 dp apart (#3695). The scan goes on behind
 * them. When the block appears, the page scrolls just enough to show the whole button. The card's polite live region speaks the line once.
 */
@Composable
internal fun NotPartOfRequest(onStartAgain: () -> Unit) {
    val reveal = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { reveal.bringIntoView() }
    Column(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(reveal)) {
        RefusalCard(text = NOT_PART_TEXT)
        Spacer(Modifier.height(8.dp))
        ClearAirPrimaryButton(text = START_SCAN_AGAIN, onClick = onStartAgain, labelStyle = ClearAirType.button)
    }
}
