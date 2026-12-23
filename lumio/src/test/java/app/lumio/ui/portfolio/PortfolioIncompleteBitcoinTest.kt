package app.lumio.ui.portfolio

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import app.lumio.home.NativeAsset
import app.lumio.network.NetworkMode
import app.lumio.otherSideOf
import app.lumio.pair.PairFixtures
import app.lumio.portfolio.PortfolioFilter
import app.lumio.portfolio.PortfolioHolding
import app.lumio.portfolio.SentencePicker
import app.lumio.portfolio.holdingOf
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.ui.home.AssetIconSpec
import java.math.BigDecimal
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/**
 * The Portfolio's Bitcoin row when an account's last scan failed part way (#3782): its total is not the whole balance, so it says "Incomplete", as the
 * wallet's account row does. A total made of complete scans says nothing. The hero total, its change and the allocation built from it carry one mark of
 * their own (#3791), counted from every holding, so a row that Hide Small Balances leaves out does not take the mark off the screen. So do the chain
 * sheet's totals and the other side's card.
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
    private fun holdingsOf(rows: List<BtcRow>, priced: Boolean = true): List<PortfolioHolding> {
        val assets = HomeBalances.bitcoin(rows)
        val prices = if (priced) assets.associate { it.assetId to Price(usd = 100_000.0, change24hPct = 1.0, asOfMs = 1L, stale = false) } else emptyMap()
        return HomeAssets.priced(assets, prices).map { holdingOf(it) }
    }

    private fun show(rows: List<BtcRow>, priced: Boolean = true, hidesSmall: (Double?) -> Boolean = { false }) =
        show(holdingsOf(rows, priced), hidesSmall = hidesSmall)

    private fun show(holdings: List<PortfolioHolding>, hidesSmall: (Double?) -> Boolean = { false }, otherSide: OtherSide? = null) {
        compose.setContent {
            ClearAirTheme {
                PortfolioScreen(
                    holdings = holdings,
                    filter = PortfolioFilter(),
                    onPick = {},
                    walletName = "Air 1",
                    showBalance = true,
                    hidesSmall = hidesSmall,
                    testnet = false,
                    recent = emptyList(),
                    names = emptyMap(),
                    zone = ZoneId.of("UTC"),
                    onOpenActivity = {},
                    onOpenRow = {},
                    otherSide = otherSide,
                    onReceive = null,
                )
            }
        }
    }

    @Test
    fun aBitcoinTotalWithAPartialScanSaysIncomplete() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = false))))

        // The hero's mark and the row's.
        incomplete().assertCountEquals(2)
    }

    @Test
    fun aBitcoinTotalWithAnUnscannedAccountSaysIncomplete() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, null)))

        incomplete().assertCountEquals(2)
    }

    @Test
    fun aPartialScanThatReadNoCoinsIsNotAnEmptySide() {
        show(listOf(BtcRow(native, snapshot(native, 0L, complete = false))), priced = false)

        // The hero has no price to show, so it draws its dash with the mark under it.
        incomplete().assertCountEquals(2)
        compose.onNodeWithText("Nothing on Mainnet Yet").assertDoesNotExist()
    }

    @Test
    fun aBitcoinTotalOfCompleteScansSaysNothingMore() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = true))))

        incomplete().assertCountEquals(0)
    }

    @Test
    fun aHiddenRowLeavesTheHerosMarkOnScreen() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = false))), hidesSmall = { true })

        incomplete().assertCountEquals(1)
    }

    @Test
    fun aPartialTotalOfNoCoinsUnderTheThresholdKeepsTheHerosMark() {
        // Priced at 0 dollars, the row is under the $1 threshold and hidden; the hero shows $0.00, which is not the whole balance.
        show(listOf(BtcRow(native, snapshot(native, 0L, complete = false))), hidesSmall = { usd -> usd != null && usd < 1.0 })

        incomplete().assertCountEquals(1)
    }

    @Test
    fun aHiddenRowOfCompleteScansLeavesNoMark() {
        show(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = true))), hidesSmall = { true })

        incomplete().assertCountEquals(0)
    }

    @Test
    fun theChainSheetMarksAllChainsAndBitcoinButNotEthereum() {
        showChainSheet(complete = false)

        // "All Chains" and "Bitcoin" carry the partial total; Ethereum's total does not.
        incomplete().assertCountEquals(2)
    }

    @Test
    fun theChainSheetOfCompleteScansSaysNothingMore() {
        showChainSheet(complete = true)

        incomplete().assertCountEquals(0)
    }

    @Test
    fun theOtherSidesCardMarksAPartialBitcoinAmount() {
        show(holdings = emptyList(), otherSide = card(incomplete = true))

        incomplete().assertCountEquals(1)
    }

    @Test
    fun theOtherSidesCardOfAWholeAmountSaysNothingMore() {
        show(holdings = emptyList(), otherSide = card(incomplete = false))

        incomplete().assertCountEquals(0)
    }

    @Test
    fun theOtherSidesCardTakesTheMarkOfItsHolding() {
        val partial = holdingsOf(listOf(BtcRow(native, snapshot(native, 50_000L, complete = false)))).single()
        val whole = holdingsOf(listOf(BtcRow(native, snapshot(native, 50_000L, complete = true)))).single()

        assertTrue(otherSideOf(partial, emptyMap(), NetworkMode.MAINNET, AssetIconSpec.Letter("B")) {}.incomplete)
        assertFalse(otherSideOf(whole, emptyMap(), NetworkMode.MAINNET, AssetIconSpec.Letter("B")) {}.incomplete)
    }

    private fun incomplete() = compose.onAllNodesWithText("Incomplete", useUnmergedTree = true)

    private fun card(incomplete: Boolean) =
        OtherSide(amount = "0.0005 BTC", network = "Bitcoin", testnet = false, icon = AssetIconSpec.Letter("B"), onSwitch = {}, incomplete = incomplete)

    private fun showChainSheet(complete: Boolean) {
        val ethereum = NetworkId(Networks.evm(1L), testnet = false)
        val eth = holdingOf(NativeAsset(NativeAsset.idOf(ethereum), "ETH", "Ethereum", ethereum, BigDecimal.ONE, usd = 4_000.0, change24h = 1.0))
        val btc = holdingsOf(listOf(BtcRow(taproot, snapshot(taproot, 150_000L, complete = true)), BtcRow(native, snapshot(native, 50_000L, complete = complete))))
        compose.setContent {
            ClearAirTheme {
                PortfolioSheet(
                    picker = SentencePicker.CHAIN,
                    onClose = {},
                    holdings = btc + eth,
                    filter = PortfolioFilter(),
                    onFilter = {},
                    accounts = emptyMap(),
                    showBalance = true,
                    familyIcon = { AssetIconSpec.Letter("C") },
                )
            }
        }
        compose.waitForIdle()
    }
}
