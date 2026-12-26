package app.lumio.ui.gate

import androidx.compose.runtime.Composable
import app.lensly.ui.gate.DURESS_UNFINISHED_MESSAGE
import app.lensly.ui.gate.DURESS_UNFINISHED_TITLE
import app.lensly.ui.navigation.ConfirmPasswordStep
import app.lensly.ui.navigation.GateLook
import app.lensly.ui.navigation.UnlockUi
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme

/** Lumio's gate in Clear Air, as the rest of Lumio is drawn. Each page sets its own theme, so the gate draws the same whatever its route. */
object ClearAirGateLook : GateLook {
    @Composable
    override fun Unlock(state: UnlockUi) = ClearAirTheme { LumioUnlockScreen(state) }

    @Composable
    override fun Unavailable(detail: String?, onClose: () -> Unit) = ClearAirTheme { LumioUnavailableScreen(detail, onClose) }

    @Composable
    override fun DuressUnfinished(onClose: () -> Unit) = ClearAirTheme {
        LumioUnavailableScreen(detail = null, onClose = onClose, title = DURESS_UNFINISHED_TITLE, message = DURESS_UNFINISHED_MESSAGE)
    }

    // The theme that LumioBackdrop gives the App Password step of the settings changes.
    @Composable
    override fun ConfirmPassword(state: UnlockUi) = LumenTheme { ClearAirTheme { ConfirmPasswordStep(state, ::lumioEraseWarning) } }
}
