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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.btc.BtcAdvanced
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSendInput
import app.lumio.btc.MAX_FEE_RATE
import app.lumio.btc.MIN_FEE_RATE
import app.lumio.btc.feeRateRangeWords
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirStopSlider
import app.lumio.ui.kit.ClearAirTone
import app.lumio.ui.kit.decorativeMark
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * A pending send of the account whose coins a new Bitcoin send may spend, and so replace it (BIP125), as the fee sheet's Coins section names it. [line]
 * is its amount, recipient, the time it was sent and its fee rate. [minRate] is the least whole fee rate at which this send replaces it, or null when no
 * rate from 1 to 1,000 sat/vB can be planned with its coins.
 */
data class PendingCoinsRow(val line: AnnotatedString, val minRate: Double?)

/**
 * The fee sheet of a Bitcoin send (F3): the fee rate as a whole number of sat/vB, a three-stop slider that sets it, and the fee warnings as one note.
 * The stops are the server's suggested rate times one half, one and two, the same rule as the EVM fee. Nothing is saved: when the sheet closes, a
 * text the field holds validly is passed to [onApply], and the send is planned again at that rate.
 *
 * While the account has a [pending] send whose coins this send may spend, a Coins section under the slider offers New Coins or the Coins of Your Pending
 * Send, with [replace] the current choice. Picking the pending send's coins raises the field to its [PendingCoinsRow.minRate] when it holds less, the sheet
 * opens at no less than it while they are picked, and while they are picked, a rate below that minimum is refused. The choice is passed to [onReplace]
 * when the sheet closes, only with a rate the field holds validly, as the rate is. With [minimum], the replacement minimum of a cancel (#2805, Decision
 * 2026-12-10), the range starts at it, the sheet opens at no less than it, and no stop below it is offered.
 */
@Composable
fun SendFeeRateSheet(
    visible: Boolean,
    suggestedRate: Double,
    rate: Double,
    networkFee: String?,
    timing: String,
    onApply: (String) -> Unit,
    onClose: () -> Unit,
    pending: PendingCoinsRow? = null,
    replace: Boolean = false,
    onReplace: (Boolean) -> Unit = {},
    minimum: Double? = null,
) {
    val palette = LocalClearAirPalette.current
    // While the pending send's coins are picked, the sheet opens at no less than their minimum, as a pick raises the field to it: the minimum rises when
    // the send grows, so the page's rate can be under it.
    val least = pending?.minRate?.takeIf { replace } ?: minimum
    var text by remember(visible, rate) { mutableStateOf(BtcSend.formatFeeRate(if (least != null) maxOf(rate, least) else rate)) }
    var useCoins by remember(visible, replace, pending != null) { mutableStateOf(replace && pending != null) }
    // Decision (2026-12-10): while the pending send's coins are picked, the range starts at the replacement minimum; with none, at 1.
    val minRate = if (useCoins) (pending?.minRate ?: MIN_FEE_RATE) else (minimum ?: MIN_FEE_RATE)
    val offered = FeeStop.entries.filter { minimum == null || stopRate(suggestedRate, it) >= minimum }
    val parsed = runCatching { BtcSendInput.feeRate(text, minRate) }
    val value = parsed.getOrNull()
    val error = parsed.exceptionOrNull()?.message?.takeIf { text.isNotBlank() }
    val selected = offered.indexOf(feeRateStop(suggestedRate, value ?: rate)).coerceAtLeast(0)
    val warnings = value?.let { BtcAdvanced.warnings(suggestedRate, it) }.orEmpty()
    ClearAirSheet(
        visible = visible,
        // A refused rate applies nothing, the coin choice included, so a send never replaces the pending send at a rate the sheet refused.
        onClose = {
            if (value != null) {
                onApply(text)
                if (pending != null) onReplace(useCoins)
            }
            onClose()
        },
        // As the approved frame us-sheet-btc draws it: the sheet starts 112 dp below the screen's top and runs to the bottom.
        top = 112.dp,
        fill = true,
    ) {
        // The content scrolls when it is taller than the sheet, so the closing line stays reachable on a short screen.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = ClearAirSpacing.lg, top = 12.dp, end = ClearAirSpacing.lg, bottom = ClearAirSpacing.lg),
        ) {
            LabelAmount(modifier = Modifier.fillMaxWidth(), baseline = false) {
                Text(text = "Network Fee", style = ClearAirType.titleL, color = palette.ink)
                Text(text = networkFee.orEmpty(), style = ClearAirType.rowValue, color = palette.ink)
            }
            Text(text = timing, style = ClearAirType.body, color = palette.ink2, modifier = Modifier.padding(top = ClearAirSpacing.xxs))
            Spacer(Modifier.height(ClearAirSpacing.md))
            if (offered.isNotEmpty()) {
                ClearAirStopSlider(
                    labels = offered.map { it.label },
                    selected = selected,
                    onSelect = { index -> text = BtcSend.formatFeeRate(stopRate(suggestedRate, offered[index])) },
                )
            }
            if (pending != null) {
                CoinsSection(pending, useCoins) { pick ->
                    useCoins = pick
                    val least = pending.minRate
                    if (pick && least != null) text = BtcSend.formatFeeRate(maxOf(value ?: rate, least))
                }
                Spacer(Modifier.height(18.dp))
            } else {
                Spacer(Modifier.height(ClearAirSpacing.md))
            }
            ClearAirField(
                label = "Fee Rate",
                value = text,
                onValueChange = { text = it },
                error = error,
                keyboard = KeyboardType.Number,
                trailing = { Text(text = "sat/vB", style = ClearAirType.rowValue, color = palette.ink2) },
            )
            Text(
                text = "Any whole number from ${feeRateRangeWords(minRate)}",
                style = ClearAirType.body,
                color = palette.ink2,
                modifier = Modifier.padding(top = ClearAirSpacing.xxs),
            )
            Spacer(Modifier.height(ClearAirSpacing.xs))
            Text(text = "A slow fee can take hours to confirm when Bitcoin is busy.", style = ClearAirType.body, color = palette.ink2)
            if (warnings.isNotEmpty()) {
                Spacer(Modifier.height(ClearAirSpacing.xs))
                ClearAirStatusMark(glyph = "!", text = warnings.joinToString(" "), tone = ClearAirTone.Pending)
            }
            Spacer(Modifier.height(ClearAirSpacing.md))
            Text(text = "Changes apply when you close this sheet.", style = ClearAirType.body, color = palette.ink2)
        }
    }
}

/**
 * The Coins section of the approved frame us-sheet-btc: the eyebrow, New Coins and the Coins of Your Pending Send as two choices, and the line under them.
 * The line is true whichever is picked: the pending send's coins are still pending, and this send replaces it only when they are picked and it pays more.
 */
@Composable
private fun CoinsSection(pending: PendingCoinsRow, useCoins: Boolean, onPick: (Boolean) -> Unit) {
    val palette = LocalClearAirPalette.current
    ClearAirEyebrow(text = "Coins", top = 22.dp, bottom = 0.dp)
    CoinsChoice(title = NEW_COINS_TITLE, line = AnnotatedString(NEW_COINS_LINE), selected = !useCoins) { onPick(false) }
    CoinsChoice(title = PENDING_COINS_TITLE, line = pending.line, selected = useCoins) { onPick(true) }
    // The mark hangs: a second line of the sentence starts under its first word, not under the mark.
    Row(modifier = Modifier.padding(top = ClearAirSpacing.xs).fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.decorativeMark())
        Spacer(Modifier.width(ClearAirSpacing.xxs))
        Text(text = PENDING_COINS_NOTE, style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.weight(1f))
    }
}

/** One choice of the Coins section: a 2 dp ink edge when it is picked, else a 1 dp hairline, as the frame's choice rows. */
@Composable
private fun CoinsChoice(title: String, line: AnnotatedString, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .padding(top = ClearAirSpacing.xs)
            .fillMaxWidth()
            .clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) palette.ink else palette.hairline, shape)
            .background(palette.sheet)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = ClearAirSpacing.md, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirRadio(selected = selected)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ClearAirType.rowTitle, color = palette.ink)
            Text(text = line, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** The texts of the Coins section, as the approved frame us-sheet-btc words them. */
internal const val NEW_COINS_TITLE = "New Coins"
internal const val NEW_COINS_LINE = "Does not replace anything"
internal const val PENDING_COINS_TITLE = "Coins of Your Pending Send"
internal const val PENDING_COINS_NOTE = "These coins belong to a send that is still pending. This send can replace it if it pays a higher fee."

/**
 * The rate of [stop] for the server's [suggested] rate, as a whole number of sat/vB from one to [MAX_FEE_RATE], the field's limit (#3133).
 * Slow rounds its half down, so it never exceeds half the suggestion, except where the one sat/vB floor applies; Normal is the suggestion and Fast its double, both rounded.
 */
internal fun stopRate(suggested: Double, stop: FeeStop): Double {
    val rate = when (stop) {
        FeeStop.Slow -> floor(suggested / 2)
        FeeStop.Normal -> suggested.roundToLong().toDouble()
        FeeStop.Fast -> (suggested * 2).roundToLong().toDouble()
    }
    return rate.coerceIn(1.0, MAX_FEE_RATE)
}

/** The stop the [rate] sits nearest to, by its distance from each stop's rate. */
internal fun feeRateStop(suggested: Double, rate: Double): FeeStop =
    FeeStop.entries.minBy { abs(stopRate(suggested, it) - rate) }
