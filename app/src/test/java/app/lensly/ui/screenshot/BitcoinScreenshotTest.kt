package app.lensly.ui.screenshot

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import app.airvault.chains.bitcoin.signer.BtcOutputScript
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.BtcReviewInput
import app.airvault.chains.bitcoin.signer.BtcReviewOutput
import app.airvault.chains.bitcoin.signer.BtcWarning
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.airvault.chains.bitcoin.signer.warnings
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.SigningAccount
import app.lensly.core.btc.BtcMultiAddressSpend
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.ui.settings.BitcoinPolicyScreen
import app.lensly.ui.settings.FeeWarningScreen
import app.lensly.ui.sign.ReviewScreen
import app.lensly.ui.sign.SAMPLE_SIGNER
import app.lensly.ui.sign.bitcoinReviewOf
import app.lensly.ui.theme.LenslyClearTheme
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.Chain
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.TxHash
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Bitcoin review in its two states, and the Bitcoin policy settings at their defaults. */
private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitcoinScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bitcoinReviewOnTestnet() = compose.snapshot("bitcoin_review_testnet") {
        BitcoinReviewAt(review = cleanReview())
    }

    @Test
    fun bitcoinReviewWithWarnings() = compose.snapshot("bitcoin_review_warnings") {
        BitcoinReviewAt(review = warnedReview())
    }

    /** The same review at 200% text on a 360 dp phone, as the closing pass of #3520 checks it against the approved frame. */
    @Test
    fun bitcoinReviewWithWarningsLarge() = compose.snapshotFramed("bitcoin_review_warnings_large", DpSize(360.dp, 800.dp), 2f, {}) {
        BitcoinReviewAt(review = warnedReview())
    }

    @Test
    fun bitcoinReviewBlockedWhileItsDetailsAreFolded() = compose.snapshot("bitcoin_review_blocked") {
        // The request fits on screen, yet Hold to sign is off and says to open the details, where its one warning is read.
        BitcoinReviewAt(review = externalInputReview())
    }

    @Test
    fun bitcoinReviewWithFeeWarnings() = compose.snapshot("bitcoin_review_fee_warnings") {
        BitcoinReviewAt(
            review = warnedReview().copy(
                feeWarnings = listOf(BtcWarning.HighFeeRate(2_857, 200), BtcWarning.HighFeeShare(417, 10)),
            ),
        )
    }

    @Test
    fun bitcoinReviewWithAMarkedInput() = compose.snapshot("bitcoin_review_risk_marked") {
        BitcoinReviewAt(review = riskMarkedReview())
    }

    /**
     * The review of the payment that spends five coins at four addresses of one account, the same unsigned request as Lumio's
     * `bitcoin_send_review_multi_address`. The review is scrolled to its first input, so the phone's frame shows all five inputs, each noted
     * as owned by this wallet. The change output is below the fold; the checks below keep it this account's own change.
     */
    @Test
    fun bitcoinReviewFromSeveralAddresses() {
        val spend = BtcMultiAddressSpend.of()
        val review = spend.lenslyReview()
        assertEquals(4, spend.coins.map { it.branch to it.index }.distinct().size, "five coins at four addresses of one account")
        assertEquals(1, spend.coins.count { it.branch == 1 }, "one coin on the change chain, the other four on the receive chain")
        assertEquals(5, review.inputs.size)
        assertTrue(review.inputs.all { it.ownerPath != null })
        assertEquals(listOf(1), review.outputs.filter { it.isOwnChange }.map { it.index })
        assertEquals(spend.amountSats, review.outputs.single { !it.isOwnChange }.amountSats)
        assertEquals(spend.feeSats, review.feeSats)
        assertTrue(review.warnings().none { it is BtcWarning.ExternalInputs || it is BtcWarning.UnverifiedAmounts })
        val account = spend.account
        val signer = SigningAccount(name = "Native SegWit", walletName = "Seed wallet", address = account.receiveAddress(0))
        compose.snapshot(
            name = "bitcoin_review_multi_address",
            beforeCapture = { scrollReviewToTop("Input 0") },
        ) {
            ReviewScreen(
                review = bitcoinReviewOf(review, account.network, account.scriptType, signer.address),
                signer = signer,
                addressNotes = emptyMap(),
                addressChain = BITCOIN_FAMILY,
                onApprove = {},
                onReject = {},
            )
        }
    }

    @Test
    fun feeWarningsAtTheirDefaults() = compose.snapshot("fee_warnings_defaults", theme = CLEAR_THEME) { FeeWarningsAtDefaults() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun feeWarningsAtTheirDefaultsNight() = compose.snapshot("fee_warnings_defaults_night", theme = CLEAR_THEME) { FeeWarningsAtDefaults() }

    @Test
    fun bitcoinPolicyAtItsDefaults() = compose.snapshot("bitcoin_policy_defaults", theme = CLEAR_THEME) { BitcoinPolicyAtDefaults() }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun bitcoinPolicyAtItsDefaultsNight() = compose.snapshot("bitcoin_policy_defaults_night", theme = CLEAR_THEME) { BitcoinPolicyAtDefaults() }

    /** The Bitcoin review as the sign flow shows it on testnet4 from a Native Segwit account. */
    @Composable
    private fun BitcoinReviewAt(review: BtcReview) {
        ReviewScreen(
            review = bitcoinReviewOf(review, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, SAMPLE_SIGNER.address),
            signer = SAMPLE_SIGNER,
            addressNotes = emptyMap(),
            addressChain = BITCOIN_FAMILY,
            onApprove = {},
            onReject = {},
        )
    }

    @Composable
    private fun FeeWarningsAtDefaults() {
        FeeWarningScreen(
            rate = 200,
            share = 10,
            onRate = {},
            onShare = {},
            onBack = {},
        )
    }

    @Composable
    private fun BitcoinPolicyAtDefaults() {
        BitcoinPolicyScreen(
            inputPolicy = InputVerificationPolicy.STRICT,
            signingSource = SigningSourcePolicy.ANY,
            ready = true,
            onInputPolicy = {},
            onSigningSource = {},
            onBack = {},
        )
    }
}

/** The account's path at receive index [index] of account 0 on testnet4, Native Segwit. */
private fun ownPath(index: Long): KeyPath = KeyPath(
    listOf(
        DeterministicWallet.hardened(84L),
        DeterministicWallet.hardened(1L),
        DeterministicWallet.hardened(0L),
        0L,
        index,
    ),
)

/** The output that input [index] of these requests spends: each input spends its own transaction's first output. */
private fun outPointOf(index: Int): OutPoint = OutPoint(TxHash(ByteVector32(ByteArray(32) { (index + 1).toByte() })), 0L)

/** A request that spends one verified input of the account, pays a receiver and returns the change to the account. */
private fun cleanReview() = BtcReview(
    inputPolicy = InputVerificationPolicy.STRICT,
    inputs = listOf(BtcReviewInput(0, outPointOf(0), 100_000L, amountVerified = true, ownerPath = ownPath(0), sequence = 0xFFFFFFFDL)),
    outputs = listOf(
        BtcReviewOutput(0, paid("tb1qzyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3apj6d3"), 30_000L, isOwnChange = false, changeIndex = null),
        BtcReviewOutput(1, paid("tb1qyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zjuhu9x"), 60_000L, isOwnChange = true, changeIndex = 0),
    ),
    feeSats = 10_000L,
    requiresConfirmation = false,
    estimatedVsize = 141L,
    lockTime = 0L,
)

/** The clean request with a second input that another signer owns: a plain warning, which the owner reads in the details. */
private fun externalInputReview() = cleanReview().copy(
    inputs = listOf(
        BtcReviewInput(0, outPointOf(0), 100_000L, amountVerified = true, ownerPath = ownPath(0), sequence = 0xFFFFFFFDL),
        BtcReviewInput(1, outPointOf(1), 50_000L, amountVerified = true, ownerPath = null, sequence = 0xFFFFFFFDL),
    ),
    outputs = listOf(
        BtcReviewOutput(0, paid("tb1qzyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3apj6d3"), 30_000L, isOwnChange = false, changeIndex = null),
        BtcReviewOutput(1, paid("tb1qyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zjuhu9x"), 110_000L, isOwnChange = true, changeIndex = 0),
    ),
)

/**
 * The clean request with its first input marked as carrying an inscription or a rune. That input is a DANGER row the owner must tick, and the
 * other input is a note that it was not checked.
 */
private fun riskMarkedReview() = cleanReview().copy(
    inputs = listOf(
        BtcReviewInput(0, outPointOf(0), 100_000L, amountVerified = true, ownerPath = ownPath(0), sequence = 0xFFFFFFFDL, riskMarked = true),
        BtcReviewInput(1, outPointOf(1), 50_000L, amountVerified = true, ownerPath = ownPath(1), sequence = 0xFFFFFFFDL),
    ),
    outputs = listOf(
        BtcReviewOutput(0, paid("tb1qzyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3apj6d3"), 30_000L, isOwnChange = false, changeIndex = null),
        BtcReviewOutput(1, paid("tb1qyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zjuhu9x"), 110_000L, isOwnChange = true, changeIndex = 0),
    ),
    estimatedVsize = 205L,
)

/**
 * A request whose input amount is not verified, with an input of another signer, and an output that names a key of the wallet but is
 * not its change. The review asks for a confirmation before it can be signed.
 */
private fun warnedReview() = BtcReview(
    inputPolicy = InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING,
    inputs = listOf(
        BtcReviewInput(0, outPointOf(0), 100_000L, amountVerified = false, ownerPath = ownPath(0), sequence = 0xFFFFFFFDL),
        BtcReviewInput(1, outPointOf(1), 50_000L, amountVerified = false, ownerPath = null, sequence = 0xFFFFFFFDL),
    ),
    outputs = listOf(
        BtcReviewOutput(0, paid("tb1qxvenxvenxvenxvenxvenxvenxvenxvenqzqps5"), 120_000L, isOwnChange = false, changeIndex = null),
        BtcReviewOutput(
            1,
            paid("tb1qg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zyldg7k6"),
            20_000L,
            isOwnChange = false,
            changeIndex = null,
            claimsOwnKey = true,
        ),
    ),
    feeSats = null,
    requiresConfirmation = true,
    estimatedVsize = 205L,
    lockTime = 0L,
)

/** The output script that pays [address] on testnet4, which the review shows as that address. */
private fun paid(address: String): BtcOutputScript = Chain.Testnet4.chainHash.let { chain ->
    BtcOutputScript.of(ByteVector(Script.write(Bitcoin.addressToPublicKeyScript(chain, address).right!!)), chain)
}

/**
 * Scrolls the review so the row labelled [label] sits at the top edge of its list. [performScrollTo] alone bottom-aligns the row, so this scrolls
 * by the measured gap in one exact [SemanticsActions.ScrollBy]. The clock advances for the gesture, then stops again for the capture.
 */
private fun ComposeContentTestRule.scrollReviewToTop(label: String) {
    mainClock.autoAdvance = true
    onNodeWithText(label).performScrollTo()
    waitForIdle()
    val scroll = onNode(hasScrollAction())
    fun gap(): Float = onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top - scroll.fetchSemanticsNode().boundsInRoot.top
    scroll.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, gap()) }
    waitForIdle()
    mainClock.autoAdvance = false
}

