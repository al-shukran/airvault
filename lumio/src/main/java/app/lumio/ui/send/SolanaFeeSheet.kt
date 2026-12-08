package app.lumio.ui.send

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirSwitchRow

/**
 * The pending send whose durable nonce a new Solana send reuses, as the fee sheet's Nonce section names it. [line] is its amount, recipient and the time it
 * was sent, such as "12.5 SOL to Lena Park · sent 14:02".
 */
data class PendingNonceRow(val line: String)

/**
 * The fee sheet of a Solana send: the network fee, and one Priority Fee switch, off by default. Solana has no fee stops, so the switch takes the place of
 * the Bitcoin and EVM slider. Nothing is saved: when the sheet closes, the switch's state is passed to [onApply], and the send is planned again with it.
 * While a send of the account is pending with the nonce value this send names, [pending] is that send, and a Nonce section under the switch says this
 * send takes its place. The account has one nonce account, so the row is not a choice: it is drawn selected and takes no tap.
 */
@Composable
fun SolanaFeeSheet(
    visible: Boolean,
    networkFee: String,
    timing: String,
    priority: Boolean,
    onApply: (Boolean) -> Unit,
    onClose: () -> Unit,
    pending: PendingNonceRow? = null,
) {
    val palette = LocalClearAirPalette.current
    var on by remember(visible, priority) { mutableStateOf(priority) }
    ClearAirSheet(
        visible = visible,
        onClose = {
            onApply(on)
            onClose()
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(ClearAirSpacing.lg)) {
            LabelAmount(modifier = Modifier.fillMaxWidth(), baseline = false) {
                Text(text = "Network Fee", style = ClearAirType.titleL, color = palette.ink)
                Text(text = networkFee, style = ClearAirType.rowValue, color = palette.ink)
            }
            Text(text = timing, style = ClearAirType.body, color = palette.ink2, modifier = Modifier.padding(top = ClearAirSpacing.xxs))
            Spacer(Modifier.height(ClearAirSpacing.lg))
            ClearAirSwitchRow(title = "Priority Fee", checked = on, onCheckedChange = { on = it })
            pending?.let { NonceReusedSection(it) }
            Spacer(Modifier.height(ClearAirSpacing.md))
            Text(text = "Changes apply when you close this sheet.", style = ClearAirType.body, color = palette.ink2)
        }
    }
}

/** The Nonce section of the approved frame us-sheet-sol: the eyebrow, the selected read-only row of the pending send, and the warning under it. */
@Composable
private fun NonceReusedSection(pending: PendingNonceRow) {
    val palette = LocalClearAirPalette.current
    ClearAirEyebrow(text = "Nonce", top = 22.dp, bottom = 0.dp)
    Row(
        modifier = Modifier
            .padding(top = ClearAirSpacing.xs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .border(2.dp, palette.ink, RoundedCornerShape(18.dp))
            .background(palette.sheet)
            .padding(horizontal = ClearAirSpacing.md, vertical = 14.dp)
            .semantics(mergeDescendants = true) { selected = true },
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirRadio(selected = true)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = NONCE_REUSED_TITLE, style = ClearAirType.rowTitle, color = palette.ink)
            Text(text = pending.line, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
    }
    // The mark hangs: a second line of the sentence starts under its first word, not under the mark.
    Row(modifier = Modifier.padding(top = ClearAirSpacing.xs).fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText)
        Spacer(Modifier.width(ClearAirSpacing.xxs))
        Text(text = NONCE_REUSED_WARNING, style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.weight(1f))
    }
}

/** The title of the pending send's row in the Nonce section. */
internal const val NONCE_REUSED_TITLE = "Nonce Reused · Your Pending Send"

/** The warning under the row: true in every case shown, since the pending send has not landed while the nonce value is the same. */
internal const val NONCE_REUSED_WARNING = "This send replaces your pending send. Only one of the two can go through."
