package app.lumio.ui.portfolio

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.btc.BtcAccountRef
import app.lumio.btc.BtcRow
import app.lumio.btc.BtcSnapshot
import app.lumio.data.price.Price
import app.lumio.home.HomeAssets
import app.lumio.home.HomeBalances
import app.lumio.pair.PairFixtures
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.holdingOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/**
 * The Portfolio's Bitcoin row when an account's last scan failed part way (#3782): its total is not the whole balance, so it says "Incomplete", as the
 * wallet's account row does. A total made of complete scans says nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp")
class PortfolioIncompleteBitcoinTest {
    @get:Rule
    val compose = createComposeRule()

    private val taproot = BtcAccountRef("wallet-a", PairFixtures.account(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.TAPROOT))
    private val native = BtcAccountRef("wallet-a", PairFixtures.account(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT))

    private fun snapshot(ref: BtcAccountRef, confirmed: Long, complete: Boolean) = BtcSnapshot(
        key = ref.key,
        identity = ref.account.receiveAddress(0),
        scannedAtMs = 1L,
        tipHeight = 100L,
        confirmedSats = confirmed,
        unconfirmedSats = 0L,
        nextReceiveIndex = 0,
        utxos = emptyList(),
        transactions = emptyList(),
        complete = complete,
    )

    /** The holdings as the Portfolio builds them: priced by [HomeAssets.priced], then made holdings. [priced] false leaves the coin with no price. */
    private fun show(rows: List<BtcRow>, priced: Boolean = true) {
        val assets = HomeBalances.bitcoin(rows)
        val prices = if (priced) assets.associate { it.assetId to Price(usd = 100_000.0, change24hPct = 1.0, asOfMs = 1L, stale = false) } else emptyMap()
        val holdings = HomeAssets.priced(assets, prices).map { holdingOf(it) }
        compose.setContent {
            ClearAirTheme {
                PortfolioScreen(
                    holdings = holdings,
                    filter = PortfolioFilter(),
                    onPick = {},
                    walletName = "Air 1",
                    showBalance = true,
                    testnet = false,
                    recent = emptyList(),
                    names = emptyMap(),
                    zone = ZoneId.of("UTC"),
                    onOpenActivity = {},
                    onOpenRow = {},
                    otherSide = null,
                    onReceive = null,
                )
            }
        }
    }

    @Test
    fun aBitcoinTotalWithAPartialScanSaysIncomplete() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = false))))

        compose.onNodeWithText("Incomplete").assertIsDisplayed()
    }

    @Test
    fun aBitcoinTotalWithAnUnscannedAccountSaysIncomplete() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, null)))

        compose.onNodeWithText("Incomplete").assertIsDisplayed()
    }

    @Test
    fun aPartialScanThatReadNoCoinsIsNotAnEmptySide() {
        show(listOf(BtcRow(native, snapshot(native, 0L, complete = false))), priced = false)

        compose.onNodeWithText("Incomplete").assertIsDisplayed()
        compose.onNodeWithText("Nothing on Mainnet Yet").assertDoesNotExist()
    }

    @Test
    fun aBitcoinTotalOfCompleteScansSaysNothingMore() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = true))))

        compose.onNodeWithText("Incomplete").assertDoesNotExist()
    }
}
