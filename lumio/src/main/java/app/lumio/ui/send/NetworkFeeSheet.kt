package app.lumio.ui.send

import app.lumio.DebugDemoData

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmAdvancedCheck
import app.lumio.evm.EvmAdvancedFields
import app.lumio.evm.EvmField
import app.lumio.evm.EvmFormat
import app.lumio.evm.PreparedSend
import app.lumio.send.cancel.EvmFee
import app.lumio.ui.kit.ClearAirAlertNote
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirLineBox
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirStopSlider
import app.lumio.ui.kit.RevealAnnouncement
import app.lumio.ui.kit.decorativeMark
import java.math.BigDecimal
import java.math.BigInteger

/** The three stops of the fee slider. Each one sets the priority fee of the suggested send, and the fee cap moves with it. */
internal enum class FeeStop(val label: String) { Slow("Slow"), Normal("Normal"), Fast("Fast") }

private const val GWEI_DECIMALS = 9

/** The sheet's note when the gas could not be estimated (#1927). */
internal const val NO_ESTIMATE_SHEET_NOTE =
    "Gas could not be estimated. The gas limit below is a starting point you can change. Unused gas is refunded. If the limit is too low, " +
        "the send can fail and still cost its fee."

/**
 * The fee and nonce sheet of an EVM send (F3, #2763). A discrete slider picks the stop, and Advanced opens the nonce, the gas limit and two gwei fields
 * for the fee cap and the priority fee. The stops scale the suggested priority fee by one half, one and two; the fee cap moves by the same amount, so it
 * never falls below the priority fee, and the nonce and the gas limit stay as they are. Nothing is saved: when the sheet closes, the send with the owner's valid fees is passed to
 * [onApply], and an edit that is refused is dropped. With [noEstimate] the gas could not be estimated, and a note says the gas limit is a starting point.
 * While [inUse] holds a pending send of the account, Advanced lists the nonces in use under the Nonce field, as the approved frame us-sheet-eth draws it
 * (#2988): Next Nonce, then each pending send, highest nonce first. A tap on a row puts its nonce in the field, and the row whose nonce the field holds is
 * selected. The nonce's warning then sits under the list instead of with the fee warnings. [least] gives the replacement minimum of a nonce: a cancel's
 * (#2805) or that of a pending send whose nonce the field holds (#3220). While the field holds a nonce with one (Decision 2026-12-10), a fee below it
 * is refused under its field and no stop below it is offered. With [nonceFixed] the nonce is [current]'s, shown and not editable, and its minimum is the
 * one checked (Replace Send, Decision 2026-12-10).
 */
@Composable
fun SendFeeSheet(
    visible: Boolean,
    suggested: PreparedSend,
    current: PreparedSend,
    timing: String,
    initiallyAdvanced: Boolean = DebugDemoData.flag("fee:advanced"),
    noEstimate: Boolean = false,
    inUse: NoncesInUse? = null,
    least: (nonce: Long) -> EvmFee? = { null },
    nonceFixed: Boolean = false,
    onApply: (PreparedSend) -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    var fields by remember(visible, current) { mutableStateOf(EvmAdvanced.fieldsOf(current)) }
    var advanced by remember(visible, current) { mutableStateOf(initiallyAdvanced) }
    val replacing = (if (nonceFixed) current.nonce else fields.nonce.trim().toLongOrNull())?.let(least)
    val check = EvmAdvanced.check(suggested, fields, replacing)
    val valid = check as? EvmAdvancedCheck.Valid
    val errors = (check as? EvmAdvancedCheck.Invalid)?.errors.orEmpty()
    val stop = stopOf(suggested, fields)
    val offered = offeredStops(suggested, replacing)
    val listed = inUse?.takeIf { advanced && it.pending.isNotEmpty() }
    val nonceWarning = valid?.let { EvmAdvanced.nonceWarning(suggested, it.send.nonce) }
    ClearAirSheet(
        visible = visible,
        onClose = {
            valid?.send?.let(onApply)
            onClose()
        },
        // As the approved frame us-sheet-eth draws it: the sheet starts 112 dp below the screen's top and runs to the bottom.
        top = 112.dp,
        fill = true,
    ) {
        // The sheet is as tall as the screen allows, so on a short screen the content scrolls and the Advanced fields stay reachable.
        val scroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(scroll).padding(top = 12.dp)) {
            // The amount sits at the end of the title's line, or moves whole to a line of its own when it does not fit beside the title (#2287).
            LabelAmount(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter), baseline = false) {
                Text(text = "Fee and Nonce", style = ClearAirType.titleL, color = palette.ink)
                Text(
                    text = valid?.let { "Up to ${EvmFormat.amount(it.send.maxFeeWei, it.send.chain.decimals, it.send.chain.symbol)}" } ?: "Check the fees",
                    style = ClearAirType.rowValue,
                    color = palette.ink,
                    textAlign = TextAlign.End,
                )
            }
            Text(text = timing, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 6.dp))
            if (noEstimate) {
                ClearAirAlertNote(text = NO_ESTIMATE_SHEET_NOTE, modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs))
            }
            Spacer(Modifier.height(10.dp))
            if (offered.isNotEmpty()) {
                ClearAirStopSlider(
                    labels = offered.map { it.label },
                    selected = offered.indexOf(stop).coerceAtLeast(0),
                    onSelect = { index -> fields = fieldsFor(suggested, offered[index], fields) },
                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                    labelLift = 2.dp,
                )
            }
            Spacer(Modifier.height(3.dp))
            Box {
                ClearAirRow(
                    title = "Advanced",
                    compact = true,
                    onClick = { advanced = !advanced },
                    expanded = advanced,
                )
                // A screen reader names the revealed fields when Advanced opens (#4127).
                if (advanced) RevealAnnouncement("Nonce, Gas Limit, Max Fee per Gas, Priority Fee")
            }
            if (advanced) Column(modifier = Modifier.fillMaxWidth()) {
                ClearAirField(
                    label = "Nonce",
                    value = fields.nonce,
                    onValueChange = { fields = fields.copy(nonce = it) },
                    error = errors[EvmField.NONCE],
                    keyboard = KeyboardType.Number,
                    readOnly = nonceFixed,
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter),
                )
                listed?.let { list ->
                    NoncesInUseSection(list, next = suggested.nonce, typed = fields.nonce, warning = nonceWarning) { nonce -> fields = fields.copy(nonce = nonce.toString()) }
                }
                ClearAirField(
                    label = "Gas Limit",
                    value = fields.gasLimit,
                    onValueChange = { fields = fields.copy(gasLimit = it) },
                    error = errors[EvmField.GAS_LIMIT],
                    keyboard = KeyboardType.Number,
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
                )
                ClearAirField(
                    label = "Max Fee per Gas",
                    value = fields.maxFeeGwei,
                    onValueChange = { fields = fields.copy(maxFeeGwei = it) },
                    error = errors[EvmField.MAX_FEE],
                    keyboard = KeyboardType.Decimal,
                    trailing = { GweiUnit() },
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
                )
                ClearAirField(
                    label = "Priority Fee",
                    value = fields.maxPriorityGwei,
                    onValueChange = { fields = fields.copy(maxPriorityGwei = it) },
                    error = errors[EvmField.MAX_PRIORITY],
                    keyboard = KeyboardType.Decimal,
                    trailing = { GweiUnit() },
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
                )
            }
            // An alert note wraps in full: a nonce warning is longer than one line, and a one-line mark would cut the sentence.
            valid?.warnings?.filterNot { listed != null && it == nonceWarning }?.forEach { warning ->
                ClearAirAlertNote(text = warning, modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs))
            }
            valid?.let { ok ->
                LabelAmount(modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.md), baseline = false) {
                    Text(text = "Max Fee", style = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 21.sp), color = palette.ink2)
                    Text(text = EvmFormat.amount(ok.send.maxFeeWei, ok.send.chain.decimals, ok.send.chain.symbol), style = ClearAirType.rowValue.copy(fontSize = 13.5.sp, lineHeight = 21.sp), color = palette.ink, textAlign = TextAlign.End)
                }
            }
            Spacer(Modifier.height(ClearAirSpacing.md))
            Text(text = "Changes apply when you close this sheet.", style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
        }
    }
}

/**
 * The nonces in use at the account, as the fee sheet lists them: [account] names the account, as the From row does, [address] is its address, and
 * [pending] holds one row for each nonce a pending send of it holds, highest first.
 */
data class NoncesInUse(val account: String, val address: String, val pending: List<PendingNonce>)

/** A pending send in the list of nonces in use: its [nonce], and [line], its amount, recipient, time and fee, such as "1,000 USDC to Bob · sent 14:02 · max fee 2.4 gwei". */
data class PendingNonce(val nonce: Long, val line: String)

/** The title of the row of the next nonce, the pending count, which a send takes when no nonce is typed. */
internal fun nextNonceTitle(nonce: Long): String = "Next Nonce · $nonce"

/** The line under the row of the next nonce. */
internal const val NEXT_NONCE_LINE = "Does not replace anything"

/** The title of the row of a pending send's nonce. */
internal fun pendingNonceTitle(nonce: Long): String = "Nonce $nonce · Your Pending Send"

/**
 * The list of nonces in use under the Nonce field, as the approved frame us-sheet-eth draws it: the eyebrow, the row of the [next] nonce, a row for each
 * pending send, and [warning], the typed nonce's warning, under them. The row whose nonce [typed] holds is selected; a tap on a row passes its nonce to [onPick].
 */
@Composable
private fun NoncesInUseSection(inUse: NoncesInUse, next: Long, typed: String, warning: String?, onPick: (Long) -> Unit) {
    val palette = LocalClearAirPalette.current
    val chosen = typed.trim().toLongOrNull()
    ClearAirEyebrow(
        text = "Nonce in Use at ${namedWithAddress(inUse.account, inUse.address)}",
        modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
        top = ClearAirSpacing.md,
        bottom = 0.dp,
        spans = { sentenceWithAddress(it, inUse.address) },
    )
    NonceChoice(title = nextNonceTitle(next), line = NEXT_NONCE_LINE, selected = chosen == next) { onPick(next) }
    inUse.pending.forEach { row ->
        NonceChoice(title = pendingNonceTitle(row.nonce), line = row.line, selected = chosen == row.nonce) { onPick(row.nonce) }
    }
    warning?.let {
        // The mark hangs: a second line of the sentence starts under its first word, not under the mark.
        Row(modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, end = ClearAirSpacing.gutter).fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Text(text = "!", style = NONCE_WARNING, color = palette.sparkText, modifier = Modifier.decorativeMark())
            Spacer(Modifier.width(ClearAirSpacing.xxs))
            Text(text = it, style = NONCE_WARNING, color = palette.sparkText, modifier = Modifier.weight(1f))
        }
    }
}

/** One row of the list of nonces in use: a radio, the title and the line. The selected row has a 2 dp ink edge, the others a 1 dp hairline. */
@Composable
private fun NonceChoice(title: String, line: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(18.dp)
    // The edge sits outside the padding, as the frame's box draws it: 69 dp tall with the hairline, 71 dp selected.
    val edge = if (selected) 2.dp else 1.dp
    Row(
        modifier = Modifier
            .padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, end = ClearAirSpacing.gutter)
            .fillMaxWidth()
            .clip(shape)
            .border(edge, if (selected) palette.ink else palette.hairline, shape)
            .background(palette.sheet)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = ClearAirSpacing.md + edge, vertical = 14.dp + edge),
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirRadio(selected = selected)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = CHOICE_TITLE, color = palette.ink)
            Text(text = line, style = CHOICE_LINE, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

// Whole line boxes, as the frame's lines are: a trimmed single line would leave each row about 8 dp shorter than drawn.
private val CHOICE_TITLE = ClearAirType.rowTitle.copy(lineHeightStyle = ClearAirLineBox)
private val CHOICE_LINE = ClearAirType.caption.copy(lineHeightStyle = ClearAirLineBox)
private val NONCE_WARNING = ClearAirType.label.copy(lineHeightStyle = ClearAirLineBox)

/** The stop of the slider that [fields] sit nearest to, by the priority fee against the suggested one. Off the stops, it is the nearest one. */
internal fun stopOf(suggested: PreparedSend, fields: EvmAdvancedFields): FeeStop {
    val priority = runCatching { weiOf(fields.maxPriorityGwei) }.getOrNull() ?: return FeeStop.Normal
    val base = suggested.maxPriorityFeePerGas
    return when {
        base.signum() == 0 -> FeeStop.Normal
        priority * FOUR < base * THREE -> FeeStop.Slow
        priority * TWO > base * THREE -> FeeStop.Fast
        else -> FeeStop.Normal
    }
}

/**
 * The fields of [stop] for [suggested]: its priority fee, and its fee cap moved by the same amount, copied onto [current]. The nonce and the gas limit
 * stay as [current] has them, so the slider never changes the nonce.
 */
internal fun fieldsFor(suggested: PreparedSend, stop: FeeStop, current: EvmAdvancedFields = EvmAdvanced.fieldsOf(suggested)): EvmAdvancedFields {
    val base = suggested.maxPriorityFeePerGas
    val priority = when (stop) {
        FeeStop.Slow -> base / TWO
        FeeStop.Normal -> base
        FeeStop.Fast -> base * TWO
    }
    val cap = suggested.maxFeePerGas + (priority - base)
    return current.copy(maxFeeGwei = gweiText(cap), maxPriorityGwei = gweiText(priority))
}

/** The stops whose fees are each at least [least], the replacement minimum of a pending send, or every stop when there is none (Decision 2026-12-10). */
internal fun offeredStops(suggested: PreparedSend, least: EvmFee?): List<FeeStop> = FeeStop.entries.filter { stop ->
    val fields = fieldsFor(suggested, stop)
    least == null || (weiOf(fields.maxFeeGwei) >= least.maxFeePerGas && weiOf(fields.maxPriorityGwei) >= least.maxPriorityFeePerGas)
}

private fun weiOf(gwei: String): BigInteger = BigDecimal(gwei).movePointRight(GWEI_DECIMALS).toBigIntegerExact()

private fun gweiText(wei: BigInteger): String = BigDecimal(wei).movePointLeft(GWEI_DECIMALS).stripTrailingZeros().toPlainString()

private val TWO = BigInteger.valueOf(2)
private val THREE = BigInteger.valueOf(3)
private val FOUR = BigInteger.valueOf(4)
/** The unit at the end of a gwei field, in the frame's mono face. */
@Composable
private fun GweiUnit() {
    Text(text = "gwei", style = ClearAirType.rowValue.copy(fontSize = 13.sp), color = LocalClearAirPalette.current.ink2)
}
