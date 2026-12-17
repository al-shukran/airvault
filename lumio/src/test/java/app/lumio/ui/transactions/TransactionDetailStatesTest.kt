package app.lumio.ui.transactions

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.PendingAttempt
import app.lumio.transactions.TxDetail
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys

/** The states of the transaction page: its title, a pending and a failed status, an unknown counterparty, and the explorer's question. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransactionDetailStatesTest {
    @get:Rule
    val compose = createComposeRule()

    private val network = NetworkId(Networks.evm(1), testnet = false)
    private val account = "0x" + "a1".repeat(20)
    private val friend = "0x" + "5c".repeat(20)

    private fun detail(
        status: TxStatus = TxStatus.CONFIRMED,
        direction: TxDirection = TxDirection.OUT,
        explorerUrl: String? = null,
        blockNumber: Long? = null,
        usd: Double? = null,
        attempt: PendingAttempt? = null,
        asset: TxAsset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18),
        unverified: Boolean = false,
    ): TxDetail = TxDetail(
        tx = LumioTx(
            id = "tx-1",
            network = network,
            account = account,
            hash = "01".repeat(32),
            timestampMs = 1_700_000_000_000L,
            asset = asset,
            amount = BigInteger.TEN.pow(17),
            direction = direction,
            fee = null,
            counterparty = friend,
            status = status,
            confirmations = 0L,
            blockNumber = blockNumber,
            inputData = null,
            memo = null,
        ),
        usd = usd,
        comment = null,
        chain = "Ethereum",
        feeText = null,
        explorerUrl = explorerUrl,
        flags = emptyList(),
        attempt = attempt,
        unverified = unverified,
    )

    private fun show(detail: TxDetail, onAddress: (String) -> Unit = {}, onExplorer: () -> Unit = {}) {
        compose.setContent {
            ClearAirTheme {
                TransactionDetailScreen(
                    detail = detail,
                    accountNames = mapOf(account to "PulsarNova #5"),
                    book = emptyList(),
                    backLabel = "Activity",
                    showBalance = true,
                    onAddress = onAddress,
                    onExplorer = onExplorer,
                    onBack = {},
                    onLock = {},
                )
            }
        }
    }

    @Test
    fun thePageIsTitledByTheTransaction() {
        show(detail())

        // The title is both the page's top bar and the status hero, so it is on the screen twice.
        assertTrue(compose.onAllNodesWithText("Sent", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** #3659: the page of an unverified token says UNVERIFIED in its status and shows the token's whole contract address, not its short form. */
    @Test
    fun anUnverifiedTokenShowsTheTagAndItsFullContractAddress() {
        val contract = "0x" + "ab".repeat(20)
        show(detail(asset = TxAsset(contract = contract, symbol = "FREE", name = "Free claim token", decimals = 18), unverified = true))

        compose.onNodeWithText("UNVERIFIED").assertIsDisplayed()
        compose.onNodeWithText(groupAddress(Keys.toChecksumAddress(contract))).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aListedTokenShowsNoTagAndNoContractAddress() {
        val contract = "0x" + "ab".repeat(20)
        show(detail(asset = TxAsset(contract = contract, symbol = "USDC", name = "USD Coin", decimals = 6)))

        compose.onNodeWithText("USD Coin").performScrollTo().assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("UNVERIFIED").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText(groupAddress(Keys.toChecksumAddress(contract))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aPendingTransactionSaysItIsConfirming() {
        show(detail(status = TxStatus.PENDING))

        compose.onNodeWithText("Confirming", substring = true).assertIsDisplayed()
    }

    @Test
    fun aFailedTransactionSaysItFailed() {
        show(detail(status = TxStatus.FAILED))

        compose.onNodeWithText("Failed", substring = true).assertIsDisplayed()
    }

    @Test
    fun aConfirmedTransactionShowsItsBlockWithThousandsSeparators() {
        show(detail(blockNumber = 41_208_337L))

        // The details sit below the fold of a phone-sized page, so the reader scrolls to them first.
        compose.onNodeWithText("Block").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("41,208,337").assertIsDisplayed()
    }

    @Test
    fun aPendingTransactionHasNoBlockRowYet() {
        show(detail(status = TxStatus.PENDING))

        assertTrue(compose.onAllNodesWithText("Block").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun anUnknownCounterpartyInvitesItsAddition() {
        show(detail())

        compose.onNodeWithText("Not in Address Book").assertIsDisplayed()
        compose.onNodeWithText("Tap to add it on Lensly").assertIsDisplayed()
    }

    @Test
    fun theAddressItselfOpensItsSheet() {
        val tapped = mutableListOf<String>()
        show(detail(), onAddress = { tapped += it })

        compose.onNodeWithText(groupAddress(Keys.toChecksumAddress(friend))).performClick()

        assertEquals(listOf(friend), tapped)
    }

    @Test
    fun theExplorerAsksBeforeItOpens() {
        var opened = false
        show(detail(explorerUrl = "https://testnet.monadexplorer.com/tx/0x01"), onExplorer = { opened = true })

        // The link sits below the fold of a phone-sized page, so the reader scrolls to it first.
        compose.onNodeWithText("View on Explorer").performScrollTo().performClick()
        compose.onNodeWithText("Open testnet.monadexplorer.com in Your Browser?").assertIsDisplayed()
        assertFalse(opened)

        compose.onNodeWithTag(TX_EXPLORER_TAG).performClick()
        assertTrue(opened)
    }

    @Test
    fun aSentTransactionWithNoExplorerOffersNoExplorerAction() {
        show(detail(explorerUrl = null))

        compose.onAllNodesWithText("View on Explorer").assertCountEquals(0)
    }

    @Test
    fun aPendingSendShowsItsCardWithItsAttemptAndItsMaxFee() {
        show(detail(status = TxStatus.PENDING, attempt = PendingAttempt(number = 1, attempts = 1, maxFee = "0.0000504 ETH", gwei = "2.4")))

        compose.onNodeWithText("Pending Send").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1 attempt · not confirmed yet · max fee 2.4 gwei").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel This Send").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Max Fee").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0.0000504 ETH").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Attempt 1, if it confirms").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Attempt 1").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aConfirmedSendShowsNoCardAndNoAttemptLines() {
        show(detail(status = TxStatus.CONFIRMED))

        assertTrue(compose.onAllNodesWithText("Pending Send").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Max Fee").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Attempt 1", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aPendingSendSaysItsValueInDollarsBesideItsStatus() {
        show(detail(status = TxStatus.PENDING, usd = 20_785.65))

        compose.onNodeWithText("\$20,785.65", substring = true).assertIsDisplayed()
    }
}
