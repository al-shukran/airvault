package app.lumio.ui.market

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.lumio.market.MarketApp
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.Gap

/** How far a sheet is dragged down before letting go closes it. */
private val SWIPE_TO_CLOSE = 48.dp

/**
 * The options of a row with a position: [app]'s logo, name, domain and network, then "Open {app}" and "Position Details". It is shown while [app]
 * is not null. A tap on the scrim, a swipe down and system Back close it.
 */
@Composable
fun PositionOptionsSheet(app: MarketApp?, onClose: () -> Unit, onOpen: (MarketApp) -> Unit, onDetails: (MarketApp) -> Unit) {
    // The last app stays drawn while the sheet leaves.
    var shown by remember { mutableStateOf(app) }
    if (app != null) shown = app
    val close by rememberUpdatedState(onClose)
    ClearAirSheet(visible = app != null, onClose = onClose) {
        val current = shown ?: return@ClearAirSheet
        Column(
            Modifier.fillMaxWidth().pointerInput(Unit) {
                var dragged = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = { if (dragged > SWIPE_TO_CLOSE.toPx()) close() },
                ) { _, amount -> dragged += amount }
            },
        ) {
            AppHead(current, detail = "${current.domain} · ${current.network}")
            ClearAirRow(title = "Open ${current.name}", onClick = { onOpen(current) }, chevron = false)
            ClearAirRow(title = "Position Details", onClick = { onDetails(current) }, chevron = false, divider = true)
            Gap(SHEET_BOTTOM)
        }
    }
}

private val SHEET_BOTTOM = 8.dp
