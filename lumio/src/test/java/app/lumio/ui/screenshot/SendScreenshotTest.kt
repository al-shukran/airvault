package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.chains.evm.CALLDATA_HASH_LABEL
import app.airvault.chains.evm.calldataHash
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.ui.components.groupAddress
import app.lensly.app.InternalAccount
import app.lumio.data.config.TransactionSettings
import app.lumio.fromRowOf
import app.lumio.mismatchBody
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.PreparedSend
import app.lumio.pair.PairFixtures
import app.lumio.tokens.Erc20
import app.lumio.tokens.Token
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirTestnetHatch
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendChoice
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendDeclinedPage
import app.lumio.ui.send.namedWithAddress
import app.lumio.ui.send.SendFeeSheet
import app.lumio.ui.send.SET_GAS_LIMIT
import app.lumio.ui.send.noEstimateAmountNote
import app.lumio.ui.send.SendLastChancePage
import app.lumio.ui.send.SendOnItsWayPage
import app.lumio.ui.send.SendOutcomePage
import app.lumio.ui.send.SendRecipientPage
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.kit.ClearAirTestnetHatch
import app.lumio.ui.send.SummaryRow
import java.math.BigInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.web3j.utils.Numeric

/**
 * The goldens of the send, one per page of the Crossing (Recipient, Amount, Review, Show to Lensly, Last Chance, On Its Way) and of the branches a send
 * can take: an invalid address, a Bitcoin address typed into an EVM send, an amount above the balance, a token asset, a first-time address, long names,
 * the fee sheet, Lensly Didn't Sign, the signature for another send, and a failed broadcast.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val monad = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val from = AccountAddresses.addressAt(HdWallet(PairFixtures.seed).accountXpub(), 0)
    private val to = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val usdc = Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
    /** The recipient of the approved review frame, whose groups are 1020 3040 5060 7080 9011 2131 4151 6171 8191 122D. */
    private val frameTo = "0x102030405060708090112131415161718191122D"
    /** The named sender of the review and mismatch frames, account 5 of Air 1 (#3762). */
    private val pulsarNova = InternalAccount(displayName = "PulsarNova", autoName = "Air 1 5", label = null, walletName = "Air 1", index = 5)
    private val longName = "Savings for the house in the countryside and the boat"
    private val signPart = "ur:eth-sign-request/golden"
    private val accounts = listOf(SendChoice(title = "NothingLess", detail = "Your account", address = "0x" + "b2".repeat(20)))
    private val book = listOf(SendChoice(title = "Lena Park", detail = "Friends", address = "0x4b1e" + "c3".repeat(16)))

    /** The approved frames of the result screens: 360 x 740 dp, the page drawn bare, with no tab bar or navigation. */
    private val SEND_FRAME = DpSize(360.dp, 740.dp)

    /** The testnet band over a page, as the navigation draws it on the testnet side. The goldens draw the page bare, so the result pages wear it here. */
    @Composable
    private fun OnTestnet(page: @Composable () -> Unit) {
        Column(modifier = Modifier.fillMaxSize()) {
            ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) { page() }
        }
    }

    /** 0.25 MON to a known recipient, from an account holding 12.5 MON, at a suggested fee cap of 161.9 gwei and a tip of 2 gwei. */
    private fun send(): PreparedSend = PreparedSend(
        chain = monad,
        index = 0,
        from = from,
        to = to,
        valueWei = BigInteger.valueOf(25).multiply(BigInteger.TEN.pow(16)),
        nonce = 7,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.valueOf(161_900_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        balanceWei = BigInteger.valueOf(125).multiply(BigInteger.TEN.pow(17)),
    )

    /** The approved frame's 360 x 740 dp, with the testnet band above the page as the app draws it on Monad Testnet. */
    private fun ComposeContentTestRule.sendFrame(name: String, content: @Composable () -> Unit) =
        lumioSnapshot(name = name, frame = DpSize(360.dp, 740.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
                ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
            }
        }

    @Test
    fun ethereumSendRecipient() = compose.gestureFrame("ethereum_send_recipient") {
        SendRecipientPage(
            value = "",
            onValueChange = {},
            error = null,
            hint = null,
            canContinue = false,
            accounts = frameAccounts,
            addressBook = frameBook,
            onPick = {},
            onScan = {},
            onContinue = {},
            backLabel = "",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** The recipient is not an address: the field says why under it, and Continue stays disabled. */
    @Test
    fun ethereumSendRecipientInvalidAddress() = compose.gestureFrame("ethereum_send_recipient_invalid_address") {
        SendRecipientPage(
            value = "bc1q9h7w3kx0g2lz8f5yt6v4r0d8qsm3p2a7kxw5e",
            onValueChange = {},
            error = "This isn't a Monad Testnet address",
            hint = "It looks like a Bitcoin address. To send BTC, start from a Bitcoin account.",
            canContinue = false,
            accounts = frameAccounts,
            addressBook = emptyList(),
            onPick = {},
            onScan = {},
            onContinue = {},
            backLabel = "",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** A Bitcoin address in an EVM send: the field says it is not for this network, and the hint says where to send BTC from. */
    @Test
    fun ethereumSendRecipientBitcoinAddress() = compose.lumioSnapshot("ethereum_send_recipient_bitcoin_address") {
        SendRecipientPage(
            value = "bc1q9h7w3kx0g2lz8f5yt6v4r0d8qsm3p2a7kxw5e",
            onValueChange = {},
            error = "This isn't a Monad Testnet address",
            hint = "It looks like a Bitcoin address. To send BTC, start from a Bitcoin account.",
            canContinue = false,
            accounts = accounts,
            addressBook = book,
            onPick = {},
            onScan = {},
            onContinue = {},
            backLabel = "Account",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun ethereumSendAmount() = compose.gestureFrame("ethereum_send_amount") { FrameAmountPage() }

    /** The amount is more than the balance: the error takes the line under the amount, and Review is disabled. */
    @Test
    fun ethereumSendAmountInsufficientFunds() = compose.gestureFrame("ethereum_send_amount_insufficient_funds") {
        SendAmountPage(
            symbol = "MON",
            toTitle = "FelixStone",
            toDetail = "Your account",
            toAddress = frameTo,
            toIndex = "#0",
            fromTitle = "PulsarNova",
            fromIndex = "#5",
            fromDetail = "12.5 MON available",
            asset = null,
            onAsset = null,
            amount = "14",
            onAmount = {},
            amountError = "More than your available 12.5 MON",
            leaves = null,
            onUseMax = {},
            networkName = monad.name,
            feeText = "Up to 0.0033999 MON",
            onFee = {},
            note = null,
            canReview = false,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** A send with a token: the coin is picked on its own row, so the note that says what was chosen is not needed. */
    @Test
    fun ethereumTokenSendAmount() = compose.lumioSnapshot("ethereum_token_send_amount") {
        SendAmountPage(
            symbol = usdc.symbol,
            toTitle = "FelixStone",
            toDetail = "Your account",
            toAddress = to,
            fromTitle = "PulsarNova",
            fromDetail = "12.5 MON available",
            asset = usdc.symbol,
            onAsset = {},
            amount = "12.5",
            onAmount = {},
            amountError = null,
            leaves = null,
            onUseMax = {},
            networkName = monad.name,
            feeText = "Up to 0.0033999 MON",
            onFee = {},
            note = null,
            canReview = true,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "Recipient",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun ethereumSendReview() = compose.sendFrame("ethereum_send_review") {
        SendReviewPage(
            heading = AnnotatedString("Send 0.25 MON from PulsarNova to FelixStone?"),
            toTitle = "FelixStone",
            toIndex = "#0",
            toDetail = "Your account · Air 1",
            toAddress = frameTo,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = listOf(
                SummaryRow("Amount", "0.25 MON"),
                SummaryRow("Max Fee", "0.0034 MON"),
                SummaryRow("Total at Most", "0.2534 MON"),
                SummaryRow("Nonce", "7"),
                SummaryRow("Network", "Monad Testnet · ID 10143"),
                fromRowOf(from, pulsarNova, "PulsarNova", 5, "Air 1"),
            ),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** The send uses the nonce of a send Lumio broadcast that is still pending: the warning, the tick box, and Show to Lensly off with its hint (#1894). */
    @Test
    fun ethereumSendReviewOwnPending() = compose.lumioSnapshot("ethereum_send_review_own_pending") {
        SendReviewPage(
            heading = AnnotatedString("Send 0.25 MON from PulsarNova to FelixStone?"),
            toTitle = "FelixStone",
            toIndex = "#0",
            toDetail = "Your account · Air 1",
            toAddress = frameTo,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = reviewRows(fromName = "PulsarNova #5 · Air 1"),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
            confirms = listOf(SendConfirm(EvmOwnPending.warning(7L), EvmOwnPending.TICK, EvmOwnPending.HINT, ticked = false, onTick = {})),
        )
    }

    /** A recipient nobody has named yet: the page says it is the first send there, and asks the owner to compare every group. */
    @Test
    fun ethereumSendReviewFirstTime() = compose.lumioSnapshot("ethereum_send_review_first_time") {
        SendReviewPage(
            heading = AnnotatedString("Send 0.25 MON from PulsarNova to ${groupAddress(to)}?"),
            toTitle = "Not in address book",
            toDetail = "",
            toAddress = to,
            validLine = "Address is valid on Monad Testnet",
            firstTime = "First time sending here. Compare every group with where you got it.",
            rows = reviewRows(fromName = "PulsarNova"),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** The recipient is in the Address Book under a name too long for one line, so the heading and the row both wrap it. */
    @Test
    fun ethereumSendReviewLongNames() = compose.lumioSnapshot("ethereum_send_review_long_names") {
        SendReviewPage(
            heading = AnnotatedString("Send 0.25 MON from PulsarNova to $longName?"),
            toTitle = longName,
            toDetail = "Address book",
            toAddress = to,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = reviewRows(fromName = "PulsarNova"),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** A token send: its review ends with the hash of the transfer's calldata, the row Lensly shows for a call it cannot read. */
    @Test
    fun ethereumTokenSendReview() = compose.lumioSnapshot("ethereum_token_send_review") {
        val calldata = Numeric.hexStringToByteArray(Erc20.transfer(to, BigInteger.valueOf(12_500_000)))
        SendReviewPage(
            heading = AnnotatedString("Send 12.5 USDC from PulsarNova to FelixStone?"),
            toTitle = "FelixStone",
            toDetail = "Your account",
            toAddress = to,
            validLine = "Address is valid on Monad Testnet",
            firstTime = null,
            rows = listOf(
                SummaryRow("Amount", "12.5 USDC"),
                SummaryRow("Max Fee", "0.0033999 MON"),
                SummaryRow("Nonce", "7"),
                SummaryRow("Network", "Monad Testnet · ID 10143"),
                SummaryRow("From", "PulsarNova"),
                SummaryRow(CALLDATA_HASH_LABEL, calldataHash(calldata), mono = true),
            ),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun ethereumSendShow() = compose.sendFrame("ethereum_send_show") {
        SendShowPage(
            parts = listOf(signPart),
            onNext = {},
            onCancel = {},
            backLabel = "Review",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /**
     * The fee sheet on the Normal stop, over the Amount page as the frame has it, with the fee cap and the tip in gwei under Advanced. The sheet
     * runs from the frame's top gap to the bottom of the frame, over the gesture strip too, so it is drawn over the whole frame.
     */
    @Test
    fun ethereumSendFeeSheet() = compose.lumioSnapshot(name = "ethereum_send_fee_sheet", frame = DpSize(360.dp, 740.dp)) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) { FrameAmountPage() }
                Box(modifier = Modifier.height(24.dp))
            }
            SendFeeSheet(
                visible = true,
                suggested = feeSend(),
                current = feeSend(),
                timing = "Arrives in about 1 second on Monad Testnet",
                initiallyAdvanced = true,
                onApply = {},
                onClose = {},
            )
        }
    }

    /** The gas could not be estimated (#1927): the Network Fee row asks for a gas limit, an alert note says why, and Review is off. */
    @Test
    fun ethereumSendAmountNoGasEstimate() = compose.gestureFrame("ethereum_send_amount_no_gas_estimate") {
        FrameAmountPage(feeText = SET_GAS_LIMIT, feeAlert = noEstimateAmountNote(BigInteger.valueOf(100_000)), leaves = null, canReview = false)
    }

    /** The fee sheet as it opens by itself when the gas could not be estimated: Advanced open, the suggested gas limit, and the note. */
    @Test
    fun ethereumSendFeeSheetNoGasEstimate() = compose.lumioSnapshot(name = "ethereum_send_fee_sheet_no_gas_estimate", frame = DpSize(360.dp, 740.dp)) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    FrameAmountPage(feeText = SET_GAS_LIMIT, feeAlert = noEstimateAmountNote(BigInteger.valueOf(100_000)), leaves = null, canReview = false)
                }
                Box(modifier = Modifier.height(24.dp))
            }
            SendFeeSheet(
                visible = true,
                suggested = feeSend(gasLimit = 100_000),
                current = feeSend(gasLimit = 100_000),
                timing = "Arrives in about 1 second on Monad Testnet",
                initiallyAdvanced = true,
                noEstimate = true,
                onApply = {},
                onClose = {},
            )
        }
    }

    @Test
    fun ethereumSendLastChance() = compose.sendFrame("ethereum_send_last_chance") {
        SendLastChancePage(
            recipient = "FelixStone",
            address = frameTo,
            amount = "0.25 MON",
            remaining = 2,
            total = TransactionSettings.DEFAULT_LAST_CHANCE_SECONDS,
            sending = false,
            onSendNow = {},
            onStop = {},
            backLabel = "Review",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** The approved sent frame for Ethereum (sent-eth, 411 dp at 100 % font), with its copy. */
    @Composable
    private fun EthereumSentFrame() = SendOnItsWayPage(
        headline = "Your ETH Is on Its Way",
        summary = "4.85 ETH to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
        network = "Ethereum",
        timing = "Waiting for the network to confirm the transaction.",
        recipient = "0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2",
        signedAtMs = GOLDEN_CLOCK_MS,
        sentAtMs = GOLDEN_CLOCK_MS,
        arrived = false,
        explorerLabel = "View on Explorer",
        onExplorer = {},
        onDone = {},
        onCancel = {},
        backLabel = "",
        onBack = {},
        onLock = {},
    )

    @Test
    fun ethereumSendOnItsWayFrame() = compose.lumioSnapshot("ethereum_send_on_its_way_frame") { EthereumSentFrame() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun ethereumSendOnItsWayFrameLight() = compose.lumioSnapshot("ethereum_send_on_its_way_frame_light") { EthereumSentFrame() }

    @Test
    fun ethereumSendOnItsWay() = compose.lumioSnapshot("ethereum_send_on_its_way", frame = SEND_FRAME) {
        OnTestnet { SendOnItsWayPage(
            headline = "Your MON Is on Its Way",
            summary = "0.25 MON to FelixStone · 0x1020 7a3e 98bc 41d5 e62f 0b87 c3a1 5d94 6e2b 122D",
            network = monad.name,
            timing = "Usually about 1 second on Monad Testnet",
            recipient = "FelixStone (0x1020 7a3e 98bc 41d5 e62f 0b87 c3a1 5d94 6e2b 122D)",
            signedAtMs = GOLDEN_CLOCK_MS,
            sentAtMs = GOLDEN_CLOCK_MS,
            arrived = false,
            explorerLabel = "View on Explorer",
            onExplorer = {},
            onDone = {},
            onCancel = {},
            backLabel = "",
            onBack = {},
            onLock = {},
        ) }
    }

    /** The network refused the transaction and the same bytes can be sent again: Try Again is the one action. */
    @Test
    fun ethereumSendFailed() = compose.lumioSnapshot("ethereum_send_failed", frame = SEND_FRAME) {
        OnTestnet { SendOutcomePage(
            heading = "Nothing Left Your Account",
            body = "Your 0.25 MON is still in ${namedWithAddress("PulsarNova", from)}. The network did not take this send.",
            bodyAddress = from,
            notes = listOf(
                "What Happened" to "The transaction could not be sent. Check the balance, then try again.",
                "What You Can Do" to "Try Again sends the same signed transaction. Lensly does not need to sign it again.",
            ),
            detail = "replacement transaction underpriced",
            bodyMinHeight = 62.dp,
            noteMinHeights = listOf(104.dp, 96.dp),
            primary = "Try Again",
            onPrimary = {},
            secondary = "Back to PulsarNova",
            onSecondary = {},
            backLabel = "",
            onBack = {},
            onLock = {},
        ) }
    }

    @Test
    fun ethereumSendLenslyDidntSign() = compose.lumioSnapshot("ethereum_send_lensly_didnt_sign", frame = SEND_FRAME) {
        OnTestnet { SendDeclinedPage(amount = "0.25 MON", fromName = "PulsarNova", fromAddress = from, backLabel = "", onBack = {}, onLock = {}) }
    }

    /** Lensly's reply answers another send, so the page says so and never broadcasts it. Scan Again is the one way on. */
    @Test
    fun ethereumSendSignatureMismatch() = compose.lumioSnapshot("ethereum_send_signature_mismatch", frame = SEND_FRAME) {
        OnTestnet { SendOutcomePage(
            heading = "This Signature Is for a Different Send",
            body = mismatchBody("0.25 MON", "PulsarNova", from),
            bodyAddress = from,
            notes = listOf(
                "What Happened" to "Lensly's reply doesn't match this send. Lumio never sends a signature that doesn't match.",
                "What You Can Do" to "On Lensly, check that it shows 0.25 MON to FelixStone, then scan its reply again.",
            ),
            detail = null,
            primary = "Scan Again",
            primaryIcon = ClearAirGlyph.SCAN,
            onPrimary = {},
            secondary = "Cancel Send",
            onSecondary = {},
            backLabel = "",
            onBack = {},
            onLock = {},
        ) }
    }

    private val frameAccounts = listOf(
        SendChoice(title = "FelixStone", detail = "Air 1", address = frameTo, index = "#0"),
        SendChoice(title = "NothingLess", detail = "Air 1", address = "0x10207a3e98bc41d5e62f0b87c3a15d946e2b127a", index = "#1"),
    )
    private val frameBook = listOf(
        SendChoice(title = "Exchange Deposit", detail = "Group Exchanges", address = "0x9f3c8a1e0d7c5b29f46e3a8d1c0b7e5f2a9c41d0"),
        SendChoice(title = "Lena Park", detail = "Group Friends", address = "0x4b1e" + "c3".repeat(16) + "a07c"),
    )

    /** A golden of a send page in the approved frame's 360 x 740 dp, with the testnet band over the page as the nav host draws it on a testnet. */
    private fun ComposeContentTestRule.gestureFrame(name: String, settleMs: Long = 0L, content: @Composable () -> Unit) =
        lumioSnapshot(name = name, settleMs = settleMs, frame = DpSize(360.dp, 740.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
                ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
                Box(modifier = Modifier.height(24.dp))
            }
        }

    /** The Amount page at 130% and 200% with a To name that would break inside a word: its Change action moves under the name (#1795). */
    @Test
    fun sendAmountLargeFont() = compose.clearAirSnapshot("send_amount_font_1_3", frame = DpSize(360.dp, 740.dp), fontScale = 1.3f) {
        FrameAmountPage(toTitle = "Family Savings and Travel Wallet", toIndex = "#1")
    }

    @Test
    fun sendAmountLargestFont() = compose.clearAirSnapshot("send_amount_font_2", frame = DpSize(360.dp, 740.dp), fontScale = 2f) {
        FrameAmountPage(toTitle = "Family Savings and Travel Wallet", toIndex = "#1")
    }

    /** The Amount page of the approved frames: 0.25 MON from PulsarNova to FelixStone, with the Monad Testnet fee and its note. */
    @Composable
    private fun FrameAmountPage(
        toTitle: String = "FelixStone",
        toIndex: String = "#0",
        feeText: String = "Up to 0.0033999 MON",
        feeAlert: String? = null,
        leaves: String? = "Leaves 12.2479 MON after the fee",
        canReview: Boolean = true,
    ) {
        SendAmountPage(
            symbol = "MON",
            toTitle = toTitle,
            toDetail = "Your account",
            toAddress = frameTo,
            toIndex = toIndex,
            fromTitle = "PulsarNova",
            fromIndex = "#5",
            fromDetail = "12.5 MON available",
            asset = null,
            onAsset = null,
            amount = "0.25",
            onAmount = {},
            amountError = null,
            leaves = leaves,
            onUseMax = {},
            networkName = monad.name,
            feeText = feeText,
            onFee = {},
            note = "Chosen for you: Monad Testnet, the network this account sends on.",
            feeAlert = feeAlert,
            canReview = canReview,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /** The send of the fee sheet: the fee cap and the tip the frame shows under Advanced, 52 and 2 gwei. */
    private fun feeSend(gasLimit: Long = 21_000): PreparedSend = PreparedSend(
        chain = monad,
        index = 0,
        from = from,
        to = to,
        valueWei = BigInteger.valueOf(25).multiply(BigInteger.TEN.pow(16)),
        nonce = 7,
        gasLimit = BigInteger.valueOf(gasLimit),
        maxFeePerGas = BigInteger.valueOf(52_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L),
        balanceWei = BigInteger.valueOf(125).multiply(BigInteger.TEN.pow(17)),
    )

    private fun reviewRows(fromName: String): List<SummaryRow> = listOf(
        SummaryRow("Amount", "0.25 MON"),
        SummaryRow("Max Fee", "0.0033999 MON"),
        SummaryRow("Total at Most", "0.2533999 MON"),
        SummaryRow("Nonce", "7"),
        SummaryRow("Network", "Monad Testnet · ID 10143"),
        SummaryRow("From", fromName),
    )
}

