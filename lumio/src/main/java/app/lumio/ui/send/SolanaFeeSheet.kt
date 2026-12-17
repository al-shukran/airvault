package app.lumio.ui.send

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import app.lumio.ui.kit.decorativeMark

/**
 * The pending send whose durable nonce a new Solana send reuses, as the fee sheet's Nonce section names it. [line] is its amount, recipient and the time it
 * was sent, such as "12.5 SOL to Lena Park · sent 14:02".
 */
data class PendingNonceRow(val line: String)

/**
 * The fee sheet of a Solana send: the network fee, and one Priority Fee switch, off by default. Solana has no fee stops, so the switch takes the place of
 * the Bitcoin and EVM slider. Nothing is saved: when the sheet closes, the switch's state is passed to [onApply], and the send is planned again with it.
 * [priorityFee] is the fee the switch adds, as text, which the line under the switch names. While a send of the account is pending with the nonce value this send names, [pending] is that send, and a Nonce section under the switch says this
 * send takes its place. The account has one nonce account, so the row is not a choice: it is drawn selected and takes no tap.
 */
@Composable
fun SolanaFeeSheet(
    visible: Boolean,
    networkFee: String,
    timing: String,
    priority: Boolean,
    priorityFee: String,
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
        // As the approved frame us-sheet-sol draws it: the sheet starts 112 dp below the screen's top and runs to the bottom.
        top = SHEET_TOP,
        fill = true,
    ) {
        // The rows sit on the page gutter, as the approved frame us-sheet-sol draws them: the switch row is full-bleed and carries the gutter itself.
        val gutter = Modifier.padding(horizontal = ClearAirSpacing.gutter)
        // The content scrolls when it is taller than the sheet (a short screen or large text). The title sits 6 dp under the handle's 6 dp band, as drawn.
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = TITLE_TOP, bottom = ClearAirSpacing.lg)) {
            LabelAmount(modifier = gutter.fillMaxWidth(), baseline = false) {
                Text(text = "Network Fee", style = ClearAirType.titleL, color = palette.ink)
                Text(text = networkFee, style = ClearAirType.rowValue, color = palette.ink)
            }
            Text(text = timing, style = ClearAirType.body, color = palette.ink2, modifier = gutter.padding(top = ClearAirSpacing.xxs))
            ClearAirSwitchRow(title = "Priority Fee", checked = on, onCheckedChange = { on = it }, compact = true)
            Text(text = priorityLine(priorityFee), style = ClearAirType.small, color = palette.ink2, modifier = gutter)
            pending?.let { NonceReusedSection(it) }
            Text(
                text = "Changes apply when you close this sheet.",
                style = ClearAirType.body,
                color = palette.ink2,
                modifier = gutter.padding(top = ClearAirSpacing.md),
            )
        }
    }
}

/** The Nonce section of the approved frame us-sheet-sol: the eyebrow, the selected read-only row of the pending send, and the warning under it. */
@Composable
private fun NonceReusedSection(pending: PendingNonceRow) {
    val palette = LocalClearAirPalette.current
    ClearAirEyebrow(text = "Nonce", modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter), top = 22.dp, bottom = 0.dp)
    Row(
        modifier = Modifier
            .padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, end = ClearAirSpacing.gutter)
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
    Row(modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, end = ClearAirSpacing.gutter).fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.decorativeMark())
        Spacer(Modifier.width(ClearAirSpacing.xxs))
        Text(text = NONCE_REUSED_WARNING, style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.weight(1f))
    }
}

/** The line under the Priority Fee switch, as the approved frame us-sheet-sol words it, with [fee] the fee the switch adds, such as "0.0000206 SOL". */
internal fun priorityLine(fee: String): String = "A priority fee of $fee can get it processed sooner."

/** The gap between the screen's top and the sheet's, and between the handle's band and the title, in the approved frame us-sheet-sol. */
private val SHEET_TOP = 112.dp
private val TITLE_TOP = 12.dp

/** The title of the pending send's row in the Nonce section. */
internal const val NONCE_REUSED_TITLE = "Nonce Reused · Your Pending Send"

/** The warning under the row: true in every case shown, since the pending send has not landed while the nonce value is the same. */
internal const val NONCE_REUSED_WARNING = "This send replaces your pending send. Only one of the two can go through."
