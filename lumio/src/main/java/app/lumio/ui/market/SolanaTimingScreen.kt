package app.lumio.ui.market

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.send.SendPage

/**
 * The body of the debug-only page that times the two scans of a Solana request on two phones. [ready] says the wallet has a Solana account to ask,
 * and [result] is how long the last request took.
 */
@Composable
internal fun SolanaTimingScreen(
    ready: Boolean,
    result: String?,
    onNormal: () -> Unit,
    onLargest: () -> Unit,
    backLabel: String,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = "Solana Scan Timing",
        backLabel = backLabel,
        offline = null,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = "Largest Request (1232 Bytes)", onClick = onLargest, enabled = ready)
            if (ready) ClearAirTextAction(text = "Normal Request (215 Bytes)", onClick = onNormal)
        },
    ) {
        Text(
            text = "Time both scans on two phones. The request holds a memo and nothing is sent.",
            style = ClearAirType.body,
            color = palette.ink,
        )
        val line = result ?: "This wallet has no Solana account.".takeUnless { ready }
        line?.let { Text(text = it, style = ClearAirType.body, color = palette.ink2, modifier = Modifier.padding(top = ClearAirSpacing.sm)) }
    }
}
