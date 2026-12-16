package app.lumio.ui.send

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.lensly.ui.theme.ClearAirSpacing
import app.lumio.ui.kit.ClearAirCheckbox
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirTone

/** One coin that a send may spend, on the Coin control page: its amount, the address that holds it, and whether the send spends it. */
data class SendCoin(val value: String, val address: String, val ticked: Boolean)

/**
 * The Coin control page of a Bitcoin send: the amount to send, then every spendable coin of the account with its address and amount, ticked when
 * the send spends it. Tapping a coin ticks or unticks it through [onToggle], with its position in [coins]. [change] and [fee] are the figures of the
 * send that the choice makes, and [refusal] says why the ticked coins cannot pay the amount and the fee: Review stays off then. [onReview]
 * returns to the amount page with the choice.
 */
@Composable
fun SendCoinControlPage(
    amount: String,
    coins: List<SendCoin>,
    onToggle: (Int) -> Unit,
    change: String,
    fee: String,
    refusal: String?,
    canReview: Boolean,
    onReview: () -> Unit,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    SendPage(
        title = "Coin Control",
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = "Review", onClick = onReview, enabled = canReview && offline == null)
        },
    ) {
        SendFactRow(label = "Amount", value = amount, amount = true)
        SendGroupHeading(text = "Coins", top = ClearAirSpacing.md)
        coins.forEachIndexed { index, coin ->
            ClearAirRow(
                title = coin.value,
                address = coin.address,
                checked = coin.ticked,
                trailing = { ClearAirCheckbox(checked = coin.ticked) },
                onClick = { onToggle(index) },
                chevron = false,
                compact = true,
                divider = index > 0,
                modifier = Modifier.fullBleed(),
            )
        }
        refusal?.let {
            ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed, modifier = Modifier.padding(top = ClearAirSpacing.xs))
        }
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        SendFactRow(label = "Change to Return", value = change, amount = true)
        SendFactRow(label = "Network Fee", value = fee, amount = true, hairline = false)
    }
}
