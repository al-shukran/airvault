package app.lumio.ui.wallets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.Clock
import app.lumio.data.WallClock
import app.lumio.ui.kit.LocalValueStacked
import app.lumio.ui.kit.ClearAirEyebrowTotal
import app.lumio.ui.kit.HIDDEN_AMOUNT
import app.lumio.ui.kit.ValueLayout
import app.lumio.ui.kit.ValueRow
import app.lumio.ui.kit.valueWidthPx
import app.lumio.ui.kit.valuesStack
import app.lumio.portfolio.PortfolioFormat
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import app.lumio.ui.kit.spokenMint
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRefreshBox
import app.lumio.ui.kit.ClearAirIncomplete
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.ui.kit.IncompleteStyle
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ClearAirWalletEmblem
import app.lumio.ui.kit.WalletEmblemTone
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.pair.PAIR_PUBLIC_ONLY
import app.lumio.ui.pair.PAIR_STEPS

/**
 * One row of the Accounts list: the wallet's [id] and [name], its [summary] line, its dollar [usd] total, or null when none of its balances has a price,
 * and its [changePct] over 24 hours. [active] marks the wallet the tabs show, which is tagged ACTIVE. [incomplete] when [usd] includes a Bitcoin total
 * that may be less than the coins held.
 */
data class WalletRow(
    val id: String,
    val name: String,
    val summary: String,
    val usd: Double?,
    val changePct: Double? = null,
    val active: Boolean = false,
    val tone: WalletEmblemTone = WalletEmblemTone.BLUE,
    val incomplete: Boolean = false,
)

/** The caption under the wallets: what a wallet is, and where its accounts are grouped. */
private const val CAPTION = "Each wallet is one Lensly vault. Open it to see its accounts, grouped by the Lensly app that owns them."

/** The caption at the approved Accounts frames' 13 on 18, smaller than the body text (issue #1427). */
private val CAPTION_STYLE = ClearAirType.body.copy(fontSize = 13.sp, lineHeight = 18.sp)

/** The wallets' total in the eyebrow row at the frames' 13 on 17, so the eyebrow sits where the frames put it (issue #1427). */
private val HEADER_TOTAL_STYLE = ClearAirType.rowValue.copy(fontSize = 13.sp, lineHeight = 17.sp)

/**
 * The Accounts tab (C1): an eyebrow over the wallets with their total and the freshness line, then a row per wallet, "Pair Another Wallet" as the one
 * text action, and the caption. The root top bar and the tab bar belong to the shell. Pulling down reads the balances again, and the spark draws under
 * the top bar. [notice] names a read that did not answer, and the balances kept from before stay on screen. While [loading], the rows hold their
 * places as skeleton bars.
 */
@Composable
fun WalletsScreen(
    rows: List<WalletRow>,
    totalUsd: Double?,
    showTotal: Boolean,
    refreshing: Boolean,
    updatedAtMs: Long?,
    notice: String?,
    onWallet: (String) -> Unit,
    onPair: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    clock: Clock = WallClock,
    refreshByPull: Boolean = false,
    loading: Boolean = false,
    incomplete: Boolean = false,
) {
    ClearAirRefreshBox(refreshByPull = refreshByPull, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = ClearAirSpacing.md)) {
            if (loading) {
                // The balances are read on the first frame of the home; until they are, the rows keep their places.
                item(key = "loading") {
                    Column {
                        LoadingRow()
                        LoadingRow()
                    }
                }
            } else if (rows.isEmpty()) {
                item(key = "intro") {
                    EmptyWallets(onPair = onPair, modifier = Modifier.fillParentMaxHeight())
                }
            } else {
                item(key = "header") {
                    WalletsHeader(
                        count = rows.size,
                        totalUsd = totalUsd,
                        showTotal = showTotal,
                        refreshing = refreshing,
                        updatedAtMs = updatedAtMs,
                        clock = clock,
                        incomplete = incomplete,
                        onRefresh = onRefresh,
                    )
                }
                notice?.let { message ->
                    item(key = "notice") {
                        WalletNotice(message = message, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
                    }
                }
                item(key = "wallets") {
                    val measurer = rememberTextMeasurer()
                    val amountOf: (Double) -> String = LocalFiat.current::amount
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
                        val valuePxs = rows.map { row -> row.usd?.let { measurer.valueWidthPx(walletValueLines(it, row.changePct, showTotal, amountOf, row.incomplete)) } }
                        val valueRows = rows.mapIndexed { index, row -> ValueRow(title = row.name, description = row.summary, valuePx = valuePxs[index]) }
                        val stacked = valuesStack(valueRows, widthPx)
                        Column {
                            rows.forEachIndexed { index, row ->
                                ClearAirRow(
                                    title = row.name,
                                    description = row.summary,
                                    leading = { ClearAirWalletEmblem(tone = row.tone) },
                                    tag = if (row.active) "ACTIVE" else null,
                                    trailing = if (row.usd == null) null else ({ WalletValue(usd = row.usd, changePct = row.changePct, shown = showTotal, incomplete = row.incomplete) }),
                                    onClick = { onWallet(row.id) },
                                    divider = index > 0,
                                    valueLayout = ValueLayout(widthPx, valuePxs[index], stacked),
                                )
                            }
                        }
                    }
                }
                item(key = "pair") {
                    ClearAirTextAction(text = "Pair Another Wallet", onClick = onPair, icon = ClearAirGlyph.PLUS, modifier = Modifier.padding(start = ClearAirSpacing.gutter + 6.dp))
                }
                item(key = "caption") {
                    Text(
                        text = CAPTION,
                        modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.sm),
                        style = CAPTION_STYLE,
                        color = LocalClearAirPalette.current.ink2,
                    )
                }
            }
        }
    }
}

/** The Accounts tab with no wallet paired: the steps in the owner's words, and the one capsule that opens the pairing page. */
@Composable
private fun EmptyWallets(onPair: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.md), verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(text = "Pair with Lensly", style = ClearAirType.titleXL, color = palette.ink)
            Spacer(Modifier.height(ClearAirSpacing.md))
            (PAIR_STEPS + PAIR_PUBLIC_ONLY).forEachIndexed { index, text ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = ClearAirSpacing.xxs), verticalAlignment = Alignment.Top) {
                    Text(text = "${index + 1}", style = ClearAirType.rowTitle, color = palette.ink3)
                    Spacer(Modifier.width(ClearAirSpacing.md))
                    Text(text = text, style = ClearAirType.body, color = palette.ink)
                }
            }
        }
        Spacer(Modifier.height(ClearAirSpacing.md))
        ClearAirPrimaryButton(text = "Scan Pairing Code", onClick = onPair)
    }
}

/** The eyebrow over the wallets, with their total at its right, and the line that says how fresh the total is. */
@Composable
private fun WalletsHeader(
    count: Int,
    totalUsd: Double?,
    showTotal: Boolean,
    refreshing: Boolean,
    updatedAtMs: Long?,
    clock: Clock,
    incomplete: Boolean,
    onRefresh: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter).refreshBalancesAction(onRefresh)) {
        // The eyebrow sits 11 dp under the top of the row, where the frames set it, not under its default 18 dp.
        ClearAirEyebrowTotal(
            text = "Lensly Wallets · $count",
            total = totalUsd?.let { LocalFiat.current.amount(it) },
            totalHidden = !showTotal,
            totalStyle = HEADER_TOTAL_STYLE,
            plainTotal = true,
            top = 14.dp,
            totalTop = 9.dp,
            incomplete = incomplete,
        )
        FreshnessLine(refreshing = refreshing, updatedAtMs = updatedAtMs, clock = clock)
    }
}

/**
 * The lines a wallet's value draws, each with its style, as [WalletValue] sets them: its dollars, masked when hidden, over its change when that is known
 * and the balances are shown, then [INCOMPLETE] when [incomplete].
 */
private fun walletValueLines(usd: Double, changePct: Double?, shown: Boolean, amountOf: (Double) -> String, incomplete: Boolean): List<Pair<String, TextStyle>> =
    listOfNotNull(
        (if (shown) amountOf(usd) else HIDDEN_AMOUNT) to ClearAirType.rowValue,
        changePct?.takeIf { shown }?.let { PortfolioFormat.change(it) to ClearAirType.body },
        (INCOMPLETE to IncompleteStyle).takeIf { incomplete },
    )

/**
 * A wallet's value at the end of its row: its dollars, and under them its change over 24 hours. Frame p2-02 sets the dollars as one plain run in ink and
 * the change in ink2 at either sign, so this screen draws them so; the shared [ClearAirAmount] keeps its look elsewhere. A hidden balance shows no change.
 * [incomplete] adds [INCOMPLETE] under them, hidden balance or not.
 */
@Composable
private fun WalletValue(usd: Double, changePct: Double?, shown: Boolean, incomplete: Boolean) {
    val palette = LocalClearAirPalette.current
    val dollars = LocalFiat.current.amount(usd)
    Column(horizontalAlignment = if (LocalValueStacked.current) Alignment.Start else Alignment.End) {
        Text(
            text = if (shown) dollars else HIDDEN_AMOUNT,
            modifier = if (shown) Modifier.spokenMint(dollars) else Modifier,
            style = ClearAirType.rowValue,
            color = palette.ink,
            maxLines = 1,
        )
        changePct?.takeIf { shown }?.let { Text(text = PortfolioFormat.change(it), style = ClearAirType.body, color = palette.ink2) }
        if (incomplete) ClearAirIncomplete()
    }
}
