package app.lumio.ui.asset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.home.Masking
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirIncomplete
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.ui.kit.IncompleteStyle
import app.lumio.ui.kit.LocalValueStacked
import app.lumio.ui.kit.ClearAirMonogram
import app.lumio.ui.kit.ClearAirPageTopBar
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ValueLayout
import app.lumio.ui.kit.ValueRow
import app.lumio.ui.kit.valueWidthPx
import app.lumio.ui.kit.valuesStack
import app.lumio.ui.transactions.monogramOf

/**
 * Holdings Breakdown (C5): one coin as the accounts hold it, asset to chain to account. Each chain's header is an eyebrow with its total on the right, and
 * each account row shows its monogram, its name, then its wallet, index and address, with the amount it holds on the right. Tapping an account opens that
 * account's page. The top bar stays put while the chains scroll. [showBalance] hides the amounts when the owner has the balances hidden.
 */
@Composable
internal fun HoldingsPage(
    title: String,
    symbol: String,
    chains: List<ChainHolding>,
    showBalance: Boolean,
    onAccount: (AccountHolding) -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    fun amountOf(holding: AccountHolding): String = Masking.amount(amountText(holding.amount, symbol), hidden = !showBalance)
    Column(modifier = Modifier.fillMaxSize().padding(vertical = ClearAirSpacing.md)) {
        ClearAirPageTopBar(title = title, backLabel = "Asset", onBack = onBack, onLock = onLock)
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            chains.forEach { chain ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ClearAirEyebrow(text = chain.chain)
                    Text(
                        text = Masking.amount(amountText(chain.total, symbol), hidden = !showBalance),
                        style = ClearAirType.body,
                        color = palette.ink2,
                    )
                }
                if (chain.incomplete) ClearAirIncomplete(Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter), TextAlign.End)
                // The accounts of a chain stack their amounts under their names together, when one name would break (#1795, D3 C).
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
                    val measurer = rememberTextMeasurer()
                    val valuePxs = chain.accounts.map { holding ->
                        measurer.valueWidthPx(listOfNotNull(amountOf(holding) to ClearAirType.rowValue, (INCOMPLETE to IncompleteStyle).takeIf { holding.incomplete }))
                    }
                    val rows = chain.accounts.mapIndexed { index, holding -> ValueRow(title = holding.name, description = holding.detail, valuePx = valuePxs[index]) }
                    val stacked = valuesStack(rows, widthPx)
                    Column {
                        chain.accounts.forEachIndexed { index, holding ->
                            ClearAirRow(
                                title = holding.name,
                                description = holding.detail,
                                address = holding.address,
                                leading = { ClearAirMonogram(text = monogramOf(holding.name, named = true)) },
                                trailing = {
                                    Column(horizontalAlignment = if (LocalValueStacked.current) Alignment.Start else Alignment.End) {
                                        Text(
                                            text = amountOf(holding),
                                            style = ClearAirType.rowValue,
                                            color = palette.ink,
                                        )
                                        if (holding.incomplete) ClearAirIncomplete()
                                    }
                                },
                                onClick = { onAccount(holding) },
                                valueLayout = ValueLayout(widthPx, valuePxs[index], stacked),
                            )
                        }
                    }
                }
            }
        }
    }
}
