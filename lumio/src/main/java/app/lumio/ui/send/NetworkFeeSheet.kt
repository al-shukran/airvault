package app.lumio.ui.send

import app.lumio.DebugDemoData

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirStopSlider
import app.lumio.ui.kit.ClearAirTone
import java.math.BigDecimal
import java.math.BigInteger

/** The three stops of the fee slider. Each one sets the priority fee of the suggested send, and the fee cap moves with it. */
internal enum class FeeStop(val label: String) { Slow("Slow"), Normal("Normal"), Fast("Fast") }

private const val GWEI_DECIMALS = 9

/**
 * The fee sheet of an EVM send (F3). A discrete slider picks the stop, and Advanced opens two gwei fields for the fee cap and the priority fee. The
 * stops scale the suggested priority fee by one half, one and two; the fee cap moves by the same amount, so it never falls below the priority fee.
 * Nothing is saved: when the sheet closes, the send with the owner's valid fees is passed to [onApply], and an edit that is refused is dropped.
 */
@Composable
fun SendFeeSheet(
    visible: Boolean,
    suggested: PreparedSend,
    current: PreparedSend,
    timing: String,
    initiallyAdvanced: Boolean = DebugDemoData.flag("fee:advanced"),
    onApply: (PreparedSend) -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    var fields by remember(visible, current) { mutableStateOf(EvmAdvanced.fieldsOf(current)) }
    var advanced by remember(visible, current) { mutableStateOf(initiallyAdvanced) }
    val check = EvmAdvanced.check(suggested, fields)
    val valid = check as? EvmAdvancedCheck.Valid
    val errors = (check as? EvmAdvancedCheck.Invalid)?.errors.orEmpty()
    val stop = stopOf(suggested, fields)
    ClearAirSheet(
        visible = visible,
        onClose = {
            valid?.send?.let(onApply)
            onClose()
        },
        top = 222.dp,
        fill = true,
    ) {
        // The sheet is as tall as the screen allows, so on a short screen the content scrolls and the Advanced fields stay reachable.
        val scroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(scroll).padding(top = 11.dp)) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter), verticalAlignment = Alignment.CenterVertically) {
                // The title is measured first at its own width, so the amount takes only the room left and wraps between words, never the title.
                Text(text = "Network Fee", style = ClearAirType.titleL, color = palette.ink)
                Text(
                    text = valid?.let { "Up to ${EvmFormat.amount(it.send.maxFeeWei, it.send.chain.decimals, it.send.chain.symbol)}" } ?: "Check the fees",
                    style = ClearAirType.rowValue,
                    color = palette.ink,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(text = timing, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 6.dp))
            Spacer(Modifier.height(10.dp))
            ClearAirStopSlider(
                labels = FeeStop.entries.map { it.label },
                selected = stop.ordinal,
                onSelect = { index -> fields = fieldsFor(suggested, FeeStop.entries[index]) },
                modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                labelLift = 2.dp,
            )
            Spacer(Modifier.height(3.dp))
            ClearAirRow(
                title = "Advanced",
                compact = true,
                onClick = { advanced = !advanced },
            )
            if (advanced) {
                ClearAirField(
                    label = "Max Fee per Gas",
                    value = fields.maxFeeGwei,
                    onValueChange = { fields = fields.copy(maxFeeGwei = it) },
                    error = errors[EvmField.MAX_FEE],
                    keyboard = KeyboardType.Decimal,
                    trailing = { GweiUnit() },
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter),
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
            valid?.warnings?.forEach { warning ->
                Spacer(Modifier.height(ClearAirSpacing.xs))
                ClearAirStatusMark(glyph = "!", text = warning, tone = ClearAirTone.Pending, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
            }
            valid?.let { ok ->
                Row(modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.md), verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "Max Fee", style = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 21.sp), color = palette.ink2)
                    Spacer(Modifier.weight(1f))
                    Text(text = EvmFormat.amount(ok.send.maxFeeWei, ok.send.chain.decimals, ok.send.chain.symbol), style = ClearAirType.rowValue.copy(fontSize = 13.5.sp, lineHeight = 21.sp), color = palette.ink)
                }
            }
            Spacer(Modifier.height(ClearAirSpacing.md))
            Text(text = "Changes apply when you close this sheet.", style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
        }
    }
}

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

/** The fields of [stop] for [suggested]: its priority fee, and its fee cap moved by the same amount. */
internal fun fieldsFor(suggested: PreparedSend, stop: FeeStop): EvmAdvancedFields {
    val base = suggested.maxPriorityFeePerGas
    val priority = when (stop) {
        FeeStop.Slow -> base / TWO
        FeeStop.Normal -> base
        FeeStop.Fast -> base * TWO
    }
    val cap = suggested.maxFeePerGas + (priority - base)
    return EvmAdvanced.fieldsOf(suggested).copy(maxFeeGwei = gweiText(cap), maxPriorityGwei = gweiText(priority))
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
