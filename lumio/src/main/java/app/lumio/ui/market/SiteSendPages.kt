package app.lumio.ui.market

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.sign.SiteSend
import app.lumio.send.SubmitState
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.send.SendHeading
import app.lumio.ui.send.SendPage
import app.lumio.ui.send.TransferMark

/** The page of the send in [sends], over the site's page. It stays until the person leaves it: it says what became of a transaction. */
@Composable
internal fun SiteSendOverlay(sends: SiteSend, onLock: () -> Unit) {
    val sending = sends.sending ?: return
    val state by sending.machine.state.collectAsState()
    Cover {
        when (val now = state) {
            is SubmitState.Failed -> SiteSendFailedPage(
                host = sending.host,
                network = sending.network,
                unknown = now.unknown,
                words = now.message,
                onTryAgain = sends::tryAgain.takeIf { now.retryable },
                onDone = sends::leave,
                onLock = onLock,
            )
            else -> SiteSendingPage(sending.network, onClose = sends::close, onLock = onLock)
        }
    }
}

/** The signed transaction is on its way to [network]. [onClose] ends the page and tells the site that the send is not confirmed. */
@Composable
internal fun SiteSendingPage(network: String, onClose: () -> Unit, onLock: () -> Unit) {
    BackHandler(onBack = onClose)
    SendPage(title = "", backLabel = "Close", offline = null, close = true, onBack = onClose, onLock = onLock) {
        TransferMark(arrived = false, size = 66.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally))
        SendHeading(text = "Sending to $network", top = 18.dp, bottom = 0.dp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

/**
 * The send that [network] did not take, or, when [unknown], one that it may have taken. [onTryAgain] sends the same signed bytes and is null when
 * they can never be accepted. [words] say what the node answered, and are empty when it gave no answer.
 */
@Composable
internal fun SiteSendFailedPage(
    host: String,
    network: String,
    unknown: Boolean,
    words: String,
    onTryAgain: (() -> Unit)?,
    onDone: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    BackHandler(onBack = onDone)
    val back = "Back to ${host.breakableHost()}"
    SendPage(
        title = "",
        backLabel = "Close",
        offline = null,
        close = true,
        onBack = onDone,
        onLock = onLock,
        bottomAction = {
            if (onTryAgain != null) {
                ClearAirPrimaryButton(text = "Try Again", onClick = onTryAgain)
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ClearAirTextAction(text = back, onClick = onDone) }
            } else {
                ClearAirPrimaryButton(text = back, onClick = onDone)
            }
        },
    ) {
        TransferMark(arrived = false, glyph = ClearAirGlyph.ALERT, size = 66.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally))
        SendHeading(
            text = if (unknown) "We Couldn't Confirm It Was Sent" else "Nothing Left Your Account",
            top = 18.dp,
            bottom = 0.dp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Centred(
            when {
                unknown -> "The transaction may have reached $network. Check the account's activity before you try again."
                // The site is not answered while these bytes can still be sent.
                onTryAgain != null -> "$network did not take the transaction."
                else -> "$network did not take the transaction, and $host was told that it failed."
            },
        )
        if (unknown) {
            if (onTryAgain != null) Centred("Try Again sends the same signed transaction. Lensly does not need to sign it again.", strong = true)
        } else if (words.isNotEmpty()) {
            Text(
                text = "What the network said",
                style = ClearAirType.caption,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Text(text = words, style = ClearAirType.body, color = palette.ink, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ColumnScope.Centred(text: String, strong: Boolean = false) {
    val palette = LocalClearAirPalette.current
    Text(
        text = text,
        style = ClearAirType.body,
        color = if (strong) palette.ink else palette.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
}
