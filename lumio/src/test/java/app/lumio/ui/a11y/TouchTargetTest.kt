package app.lumio.ui.a11y

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ProviderInfo
import app.lumio.data.provider.ProviderKind
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.market.MarketChip
import app.lumio.transactions.ActivityFilter
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.PendingAttemptRow
import app.lumio.transactions.ReplaceFrames
import app.lumio.transactions.TxDetail
import app.lumio.ui.asset.AssetPage
import app.lumio.data.price.ChartFrame
import app.lumio.ui.home.HomeScreen
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.ui.market.ChipRow
import app.lumio.ui.send.AttemptsCard
import app.lumio.ui.send.CancelReviewPage
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.ReplaceEditPage
import app.lumio.ui.send.SendOutcomePage
import app.lumio.ui.settings.PROVIDER_WEBSITE_TAG
import app.lumio.ui.settings.ProviderOrderRow
import app.lumio.ui.settings.ProviderPage
import app.lumio.ui.settings.ProviderStatus
import app.lumio.ui.transactions.ActivityList
import app.lumio.ui.transactions.TransactionDetailScreen
import app.lumio.ui.wallets.AccountScreen
import app.lumio.wallets.WalletAccount
import app.lumio.watchlist.WatchlistSort
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Each Lumio control of #4125 has interactive bounds of at least 48 x 48 dp. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h2000dp-mdpi")
class TouchTargetTest {

    @get:Rule
    val compose = createComposeRule()

    private val clickTarget = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
    private val network = NetworkId(Networks.evm(1), testnet = false)
    private val address = "0x" + "a1".repeat(20)

    @Test
    fun assetChartRangeTabs() {
        compose.setContent {
            ClearAirTheme {
                AssetPage(
                    name = "Ether", symbol = "ETH", icon = {}, priceText = "$1", change = null, series = null,
                    range = ChartFrame.entries.first(), onRange = {}, watched = false, onWatch = {}, held = null,
                    onHoldings = {}, accounts = emptyList(), onBack = {}, onLock = {}, onAllActivity = {}, activity = {},
                )
            }
        }
        ChartFrame.entries.forEach { assertTarget(hasText(it.label)) }
    }

    @Test
    fun accountAddressCopyRow() {
        val account = WalletAccount(
            walletId = "wallet-demo",
            id = AccountId.of(Networks.evm(1), address),
            index = 0,
            networkName = "Demo",
            coin = null,
            balance = null,
        )
        compose.setContent {
            ClearAirTheme { AccountScreen(walletName = "Air 1", account = account, showBalance = true, onSend = {}, onReceive = {}) }
        }
        compose.onNode(clickTarget and hasAnyDescendant(hasTestTag(ADDRESS_LINE_TAG)), useUnmergedTree = true)
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun transactionHashCopyRow() {
        val detail = TxDetail(
            tx = LumioTx(
                id = "tx-1",
                network = network,
                account = address,
                hash = "01".repeat(32),
                timestampMs = 1_700_000_000_000L,
                asset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18),
                amount = BigInteger.TEN.pow(17),
                direction = TxDirection.OUT,
                fee = null,
                counterparty = "0x" + "5c".repeat(20),
                status = TxStatus.CONFIRMED,
                confirmations = 120L,
                inputData = null,
                memo = null,
            ),
            usd = null, comment = null, chain = "Ethereum", feeText = null, explorerUrl = null, flags = emptyList(),
        )
        compose.setContent {
            ClearAirTheme {
                TransactionDetailScreen(
                    detail = detail, accountNames = emptyMap(), book = emptyList(), backLabel = "Activity", showBalance = true,
                    onAddress = {}, onExplorer = {}, onBack = {}, onLock = {},
                )
            }
        }
        assertTarget(hasText("Hash"))
    }

    @Test
    fun showSpamAction() {
        compose.setContent {
            ClearAirTheme {
                ActivityList(
                    items = emptyList(), filter = ActivityFilter(), onFilter = {}, families = emptyList(), names = emptyMap(),
                    spamHidden = 2, showingSpam = false, onShowSpam = {}, showBalance = true, zone = ZoneOffset.UTC,
                    nowMs = 0L, onOpen = {},
                )
            }
        }
        assertTarget(hasText("Show"))
    }

    @Test
    fun emptyWatchlistActionsAreSeparate48DpTargets() {
        compose.setContent {
            ClearAirTheme {
                HomeScreen(emptyList(), WatchlistSort.MARKET_CAP, false, null, {}, {}, {}, {}, {}, {})
            }
        }
        assertTarget(hasText("Add to Watchlist"))
        assertTarget(hasText("Restore Top Coins"))
        val add = compose.onNode(clickTarget and hasText("Add to Watchlist")).getUnclippedBoundsInRoot()
        val restore = compose.onNode(clickTarget and hasText("Restore Top Coins")).getUnclippedBoundsInRoot()
        assertTrue("the two targets do not overlap", add.bottom <= restore.top + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w411dp-h2000dp-280dpi")
    fun emptyWatchlistActionsAre48DpAt175PxPerDp() = emptyWatchlistActionsAre48Dp()

    @Test
    @Config(qualifiers = "w411dp-h2000dp-440dpi")
    fun emptyWatchlistActionsAre48DpAt275PxPerDp() = emptyWatchlistActionsAre48Dp()

    private fun emptyWatchlistActionsAre48Dp() {
        compose.setContent {
            ClearAirTheme {
                HomeScreen(emptyList(), WatchlistSort.MARKET_CAP, false, null, {}, {}, {}, {}, {}, {})
            }
        }
        // Strict: assertHeightIsAtLeast allows 0.5 dp less, which hides a press area of 47.6 dp at 2.75 px per dp.
        for (label in listOf("Add to Watchlist", "Restore Top Coins")) {
            val bounds = compose.onNode(clickTarget and hasText(label)).getUnclippedBoundsInRoot()
            val height = bounds.bottom - bounds.top
            assertTrue("$label press area is $height", height >= 48.dp)
        }
    }

    @Test
    fun replaceChangeLinks() {
        compose.setContent {
            ClearAirTheme {
                ReplaceEditPage(
                    view = ReplaceFrames.reditEth(), onChangeRecipient = {}, onChangeAmount = {}, onChangeFee = {}, onReview = {},
                    canReview = true, onExplorer = null, backLabel = "", offline = null, onBack = {}, onLock = {},
                )
            }
        }
        assertTarget(hasText(EvmReplace.CHANGE_RECIPIENT))
        val links = compose.onAllNodes(clickTarget and hasText(EvmReplace.CHANGE))
        assertTrue("amount and fee links", links.fetchSemanticsNodes().size == 2)
        for (index in 0..1) links[index].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun cancelChangeFeeLink() {
        val copy = EvmCancelCopy(
            amount = "1 ETH", token = null, native = "ETH", attempt = 1, sendMaxFee = "0.001 ETH", sendGwei = "10",
            recipient = "0x" + "5c".repeat(20), recipientName = null, nonce = 4L, ownName = "Air 1", ownLine = "", ownAddress = address,
            cancelFee = "0.002 ETH", cancelGwei = "20", above = true, network = "Ethereum",
        )
        compose.setContent {
            ClearAirTheme { CancelReviewPage(copy = copy, onCancel = {}, onChangeFee = {}, backLabel = "", offline = null, onBack = {}, onLock = {}) }
        }
        assertTarget(hasText(EvmCancelCopy.CHANGE_FEE))
    }

    @Test
    fun technicalDetailsDisclosure() {
        compose.setContent {
            ClearAirTheme {
                SendOutcomePage(
                    heading = "Not Sent", body = "The send failed.", notes = listOf("Reason" to "The node refused it."), detail = "code -32000",
                    primary = "Try Again", onPrimary = {}, secondary = null, onSecondary = null, backLabel = "", onBack = {}, onLock = {},
                )
            }
        }
        assertTarget(hasText("Technical Details"))
    }

    @Test
    fun attemptTransactionIdRow() {
        val row = PendingAttemptRow(
            title = "Attempt 1", kind = null, fee = "0.001 ETH", sent = "12:00", txid = "0x" + "9c".repeat(32),
            line = "Waiting", tag = "Pending",
        )
        compose.setContent { ClearAirTheme { AttemptsCard(attempts = listOf(row), onExplorer = {}) } }
        assertTarget(hasText(row.shortTxid))
    }

    @Test
    fun providerWebsiteRow() {
        compose.setContent {
            ClearAirTheme {
                ProviderPage(
                    name = "Blockscout", status = ProviderStatus.Ready, enabled = true, onEnabled = {},
                    info = ProviderInfo(usedFor = "Balances", website = "blockscout.com", kind = ProviderKind.entries.first()),
                    tags = emptyList(), networks = emptyList(), keyed = false, keyRequired = false, savedTail = null, offline = null,
                    onSaveKey = {}, onBack = {}, onLock = {},
                )
            }
        }
        assertTarget(hasTestTag(PROVIDER_WEBSITE_TAG))
    }

    @Test
    fun providerOrderText() {
        compose.setContent {
            ClearAirTheme { ProviderOrderRow(number = 1, title = "Blockscout", status = ProviderStatus.Ready, detail = null, onClick = {}) }
        }
        assertTarget(hasText("Blockscout", substring = true))
    }

    @Test
    fun exploreChips() {
        compose.setContent { ClearAirTheme { ChipRow(selected = MarketChip.ALL, onSelect = {}) } }
        MarketChip.entries.forEach { assertTarget(hasText(it.label)) }
    }

    private fun assertTarget(matcher: SemanticsMatcher) {
        compose.onNode(clickTarget and matcher).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }
}
