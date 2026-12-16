package app.lumio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.core.model.AccountId
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.testVaultGate
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnly
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.btc.AUTO_CHOICE_SHORT_WORDS
import app.lumio.btc.BtcSendInput
import app.lumio.btc.BtcSpendable
import app.lumio.btc.OrdState
import app.lumio.btc.PENDING_SPEND_WORDS
import app.lumio.btc.SHORT_CHOICE_WORDS
import app.lumio.btc.btcText
import app.lumio.btc.outpointOf
import app.lumio.btc.scriptOf
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.network.NetworkMode
import app.lumio.pair.PairAddressBooks
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxHash
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import java.io.File
import java.io.IOException
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Bitcoin Amount page and its Use Max work from the newest read of the coins: the one made when the page opened, or the one a review made. */
@RunWith(RobolectricTestRunner::class)
class BtcSendRouteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val database by lazy { LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "lumio.db")) }

    @After
    fun closeDatabase() {
        database.close()
    }

    private val account: BtcWatchOnlyAccount = BtcWatchOnly.accounts(PairFixtures.seed, BtcNetwork.TESTNET4).first()

    /** The coins the next read gives. */
    @Volatile
    private var coins: BtcSpendable = poolOf(100_000L)

    /** The send attempts the next read of the vault gives. */
    @Volatile
    private var stored: List<SendAttempt> = emptyList()

    /** Whether the next read of the coins fails. */
    @Volatile
    private var readFails = false

    /** The fee estimates the send reads, held until a test completes them, as a slow server would. */
    private val estimates = CompletableDeferred<Map<Int, Double>?>()

    @Test
    fun theAmountPageReadsTheCoinsAgainWhenItOpens() {
        showSend(openVaultWithBitcoinWallet())
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        Snapshot.sendApplyNotifications()
        coins = poolOf(50_000L)
        continueToAmount()
        // The read runs off the main thread, so waitForIdle does not wait for it: wait until the page shows coins.
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(50_000L)} available") || shown("${btcText(100_000L)} available") }

        assertTrue(shown("${btcText(50_000L)} available"), "The Amount page shows the coins read before it opened.")
    }

    @Test
    fun aRefusedReviewLeavesUseMaxOnTheCoinsTheReviewRead() {
        showSend(openVaultWithBitcoinWallet())
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(amountSats() > 50_000L)

        // The coins drop before the review, so the review refuses the amount Use Max filled from the read the page opened with.
        coins = poolOf(50_000L)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("More than your available", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        assertTrue(shown("${btcText(50_000L)} available"), "The page still shows the coins the review did not use.")
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitForIdle()
        val max = amountSats()
        assertTrue(max in 1..50_000L, "Use Max filled $max sat, more than the coins the review read.")
    }

    @Test
    fun aReadThatWorksWhenThePageOpensAgainClearsTheWordsOfAFailedOne() {
        showSend(openVaultWithBitcoinWallet())
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        readFails = true
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(READ_FAILED, substring = true).fetchSemanticsNodes().isNotEmpty() }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        Snapshot.sendApplyNotifications()
        readFails = false
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }

        assertFalse(compose.onAllNodesWithText(READ_FAILED, substring = true).fetchSemanticsNodes().isNotEmpty(), "The page says the network could not be read next to the coins it read.")
    }

    @Test
    fun theFeeSheetOpensWhenTheCoinsCannotPayTheSend() {
        showSend(openVaultWithBitcoinWallet())
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        // The amount fits the one coin, but its fee does not: the send cannot be planned (#3042).
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.00099999")
        compose.waitUntil(timeoutMillis = 10_000) { shown("Not covered") }

        compose.onAllNodesWithText("Not covered")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(SHEET_LINE) }
        assertTrue(shown(SHEET_LINE), "The fee sheet opens while the send cannot be planned, so the rate can be changed.")
    }

    @Test
    fun theAmountPageSaysWhyTheAutomaticChoiceCannotPay() {
        // #3102: one free coin of 30,000 sat, the others held by a pending send Lumio has no attempt for. The amount is within the free coin, but not
        // with its fee, at any rate the field accepts.
        coins = poolOf(30_000L, heldByPendingSend = true)
        openAmountPage("${btcText(30_000L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0002995")
        compose.waitUntil(timeoutMillis = 10_000) { shown("Not covered") }

        assertTrue(shownPart(AUTO_CHOICE_SHORT_WORDS), "The Amount page says why the send cannot be planned.")
        assertFalse(shownPart(PENDING_SPEND_WORDS), "The page names a Pending Send that Lumio has no attempt for.")
        assertTrue(compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isEmpty(), "Review is offered for a send that cannot be planned.")
    }

    @Test
    fun anAffordableSendShowsNoReason() {
        coins = poolOf(30_000L, heldByPendingSend = true)
        openAmountPage("${btcText(30_000L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0002")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }

        assertFalse(shownPart(AUTO_CHOICE_SHORT_WORDS), "The page refuses a send the coins pay.")
    }

    @Test
    fun aCoinChoiceKeepsItsOwnRefusal() {
        openAmountPage("${btcText(100_000L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0005")
        compose.waitUntil(timeoutMillis = 10_000) { shown(spendsRowText(1)) }
        compose.onNodeWithText(spendsRowText(1)).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Coin Control") }
        // Unticking the only coin leaves a choice that pays nothing.
        compose.onNodeWithText(btcText(100_000L)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(SHORT_CHOICE_WORDS) }

        assertFalse(shownPart(AUTO_CHOICE_SHORT_WORDS), "The coin control page shows the automatic choice's words for the owner's own choice.")
    }

    @Test
    fun aRefusedReviewSaysWhyTheAutomaticChoiceCannotPay() {
        // The page plans on one free coin; before the review, the coins drop and the rest are held by a pending send Lumio has no attempt for, so the
        // review's automatic choice cannot pay. The page shows the automatic choice's words, not the plan's Pending Send words (#3102).
        coins = poolOf(30_000L)
        openAmountPage("${btcText(30_000L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0002")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        coins = poolOf(20_100L, heldByPendingSend = true)
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(AUTO_CHOICE_SHORT_WORDS) || shownPart(PENDING_SPEND_WORDS) }

        assertTrue(shownPart(AUTO_CHOICE_SHORT_WORDS), "The Amount page says why the review could not plan the send.")
        assertFalse(shownPart(PENDING_SPEND_WORDS), "The page names a Pending Send that Lumio has no attempt for.")
    }

    @Test
    fun aUseMaxRefusalOutranksTheAutomaticChoiceWords() {
        // One coin of 700 sat: 600 sat and its fee do not fit, and Use Max leaves less than the dust limit after the fee.
        coins = poolOf(700L)
        openAmountPage("${btcText(700L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.000006")
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(AUTO_CHOICE_SHORT_WORDS) }
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(USE_MAX_SHORT) }

        assertFalse(shownPart(AUTO_CHOICE_SHORT_WORDS), "The automatic choice's words show while another refusal applies.")
    }

    @Test
    fun useMaxDoesNotNameAPendingSendLumioHasNoAttemptFor() {
        // #3117: one plain coin of 700 sat, which the fee takes down to less than the dust limit; the other coins are held by a pending send that Lumio
        // has no attempt for, so Pending Send cannot replace or cancel it.
        coins = poolOf(700L, heldByPendingSend = true)
        openAmountPage("${btcText(700L)} available")
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(AUTO_CHOICE_SHORT_WORDS) || shownPart(PENDING_SPEND_WORDS) }

        assertFalse(shownPart(PENDING_SPEND_WORDS), "Use Max names a Pending Send that Lumio has no attempt for.")
        assertTrue(shownPart(AUTO_CHOICE_SHORT_WORDS), "Use Max says why it cannot fill the amount.")
    }

    @Test
    fun useMaxNamesThePendingSendLumioCanReplace() {
        // The same coins, but the pending send that holds the other coin is an attempt Lumio stored, so Pending Send can replace or cancel it.
        val held = pendingCoin(40_000L)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held)))
        stored = listOf(attemptSpending(held))
        openAmountPage("${btcText(700L)} available")
        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(AUTO_CHOICE_SHORT_WORDS) || shownPart(PENDING_SPEND_WORDS) }

        assertTrue(shownPart(PENDING_SPEND_WORDS), "Use Max does not point to the Pending Send that can replace or cancel the send holding the coins.")
        assertFalse(shownPart(AUTO_CHOICE_SHORT_WORDS), "Use Max shows the automatic choice's words for a send Lumio can replace.")
    }

    @Test
    fun useMaxCountsThePendingSendsCoinsOnceTheyArePickedAndReviewAcceptsIt() {
        // #3121: one plain coin of 700 sat and a pending send's coin of 40,000 sat that Lumio stored an attempt for. Once the fee sheet picks that send's
        // coins, the page counts 40,700 sat as available, and Use Max fills the most those coins pay instead of refusing with the Pending Send words.
        val held = pendingCoin(40_000L)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held)))
        stored = listOf(attemptSpending(held))
        openAmountPage("${btcText(700L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0001")
        compose.waitUntil(timeoutMillis = 10_000) { shown("Not covered") }
        compose.onAllNodesWithText("Not covered")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(SHEET_LINE) }
        compose.onNodeWithText("Coins of Your Pending Send", useUnmergedTree = true).performScrollTo()
        compose.onNodeWithText("Coins of Your Pending Send").performSemanticsAction(SemanticsActions.OnClick)
        closeFeeSheet()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(40_700L)} available") }
        assertFalse(shownPart(PENDING_SPEND_WORDS), "The page shows the Pending Send words before Use Max.")

        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(shownPart(PENDING_SPEND_WORDS), "Use Max refuses with the Pending Send words while that send's coins are picked.")
        val filled = amountSats()
        assertTrue(filled in 10_001L until 40_700L, "Use Max filled $filled sat, not the most the pending send's coins and the plain coin pay.")

        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Send ${btcText(filled)} from") }
        assertTrue(shownPart("Send ${btcText(filled)} from"), "Review does not accept the amount Use Max filled.")
    }

    @Test
    fun aRateRefusedUnderTheMinimumAppliesNeitherTheRateNorThePendingSendsCoins() {
        // The pending send paid 10,000 sat over 100 vB. After its coins are picked, the sheet refuses 2 sat/vB, under the least replacement rate.
        // Closing it applies nothing, so the send is not planned to replace the pending send at a rate the sheet refused.
        val held = pendingCoin(40_000L)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held)))
        stored = listOf(attemptSpending(held, feeSats = 10_000, vsize = 100))
        openAmountPage("${btcText(700L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0001")
        compose.waitUntil(timeoutMillis = 10_000) { shown("Not covered") }
        compose.onAllNodesWithText("Not covered")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(SHEET_LINE) }
        val before = sheetRate()
        compose.onNodeWithText("Coins of Your Pending Send", useUnmergedTree = true).performScrollTo()
        compose.onNodeWithText("Coins of Your Pending Send").performSemanticsAction(SemanticsActions.OnClick)
        rateField().performTextClearance()
        rateField().performTextInput("2")
        compose.waitForIdle()
        assertTrue(shownPart("The fee rate must be from "), "The sheet accepts 2 sat/vB under the replacement minimum.")
        closeFeeSheet()
        compose.waitForIdle()

        assertTrue(shown("${btcText(700L)} available"), "Closing a sheet that refused its rate applied the pick of the pending send's coins.")
        compose.onAllNodesWithText("Not covered")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(SHEET_LINE) }
        assertEquals(before, sheetRate(), "Closing a sheet that refused its rate changed the rate.")
    }

    @Test
    fun useMaxWhileReplacingAtARateUnderTheMinimumPaysTheMinimumAtReview() {
        // #3127: the pending send paid 10,000 sat over 1,000 vB, so its replacement minimum is that fee plus one sat per vB of the new send. Its coins
        // are picked at the least replacement rate for a send with change; Use Max leaves no change, so the send is smaller and that rate is under
        // its minimum. Use Max and Review still pay the replacement minimum, with no change, and Review shows the effective rate.
        val held = pendingCoin(40_000L)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held)))
        stored = listOf(attemptSpending(held, feeSats = 10_000, vsize = 1_000))
        openAmountPage("${btcText(700L)} available")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0001")
        compose.waitUntil(timeoutMillis = 10_000) { shown("Not covered") }
        compose.onAllNodesWithText("Not covered")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(SHEET_LINE) }
        compose.onNodeWithText("Coins of Your Pending Send", useUnmergedTree = true).performScrollTo()
        compose.onNodeWithText("Coins of Your Pending Send").performSemanticsAction(SemanticsActions.OnClick)
        closeFeeSheet()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(40_700L)} available") }

        compose.onNodeWithText("Use Max").performScrollTo().performClick()
        compose.waitForIdle()
        val filled = amountSats()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Send ${btcText(filled)} from") }

        // The 700 sat coin adds more fee at the minimum's rate than it holds, so Use Max leaves it out and the send spends the pending coin only.
        val fee = 40_000L - filled
        assertTrue(fee > 10_000L, "Use Max left $fee sat for the fee, under the 10,000 sat the pending send paid.")
        assertTrue(shown("1 Input"), "Use Max counted a coin that adds more fee than it holds.")
        assertTrue(shown(btcText(fee)), "Review does not pay the replacement minimum of $fee sat as its fee.")
        assertFalse(shown("Change"), "Review pays part of the replacement minimum back as change.")
        assertTrue(shown("Effective Rate"), "Review does not show the rate the raised fee pays.")
    }

    @Test
    fun closingTheFeeSheetWithNoChangeLetsTheEstimateReplaceTheFallbackRate() {
        openFeeSheetBeforeTheEstimate()
        closeFeeSheet()
        estimates.complete(mapOf(3 to 12.0))
        compose.waitForIdle()

        openFeeSheet()
        assertEquals("12", sheetRate(), "A close with no change counts as a typed rate, so the network's estimate never replaces the fallback (#3101).")
    }

    @Test
    fun aRateTypedInTheFeeSheetIsKeptWhenTheEstimateArrives() {
        openFeeSheetBeforeTheEstimate()
        rateField().performTextClearance()
        rateField().performTextInput("5")
        closeFeeSheet()
        estimates.complete(mapOf(3 to 12.0))
        compose.waitForIdle()

        openFeeSheet()
        assertEquals("5", sheetRate(), "The network's estimate replaced a rate typed in the fee sheet.")
    }

    @Test
    fun aRateTypedInTheOpenFeeSheetIsKeptWhenTheEstimateArrives() {
        openFeeSheetBeforeTheEstimate()
        rateField().performTextClearance()
        rateField().performTextInput("5")
        estimates.complete(mapOf(3 to 12.0))
        compose.waitForIdle()
        assertEquals("5", sheetRate(), "The estimate replaced a rate typed in the open fee sheet (#3112).")
        closeFeeSheet()

        openFeeSheet()
        assertEquals("5", sheetRate(), "The estimate that arrived while the fee sheet was open replaced the rate typed there (#3112).")
    }

    @Test
    fun anEstimateThatArrivesWhileTheFeeSheetIsOpenReplacesTheUnchangedRateOnClose() {
        openFeeSheetBeforeTheEstimate()
        estimates.complete(mapOf(3 to 12.0))
        compose.waitForIdle()
        assertEquals("2", sheetRate(), "The open fee sheet keeps what it shows while the estimate arrives.")
        closeFeeSheet()

        openFeeSheet()
        assertEquals("12", sheetRate(), "A close with no change kept the fallback rate over the estimate that arrived while the sheet was open.")
    }

    @Test
    fun aRateTypedInTheFeeSheetIsKeptAcrossARotation() {
        val restoration = StateRestorationTester(compose)
        openFeeSheetBeforeTheEstimate(restoration)
        rateField().performTextClearance()
        rateField().performTextInput("5")
        closeFeeSheet()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        estimates.complete(mapOf(3 to 12.0))
        compose.waitForIdle()

        openFeeSheet()
        assertEquals("5", sheetRate(), "A rotation dropped that a rate was typed, so the network's estimate replaced it (#3114).")
    }

    /** #3810: the review names the cancel the request carries, and prices it from the rate the review shows: the Fast stop of the fallback 2 sat/vB. */
    @Config(qualifiers = "w411dp-h2000dp-port-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theReviewShowsTheCancelThatTheRequestCarries() {
        openReviewWithCancel()

        assertTrue(shownPart(cancelRow(4)), "The review does not show the cancel: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertTrue(shown("Also signed: a cancel back to this wallet's own address"), "The cancel row does not say where the cancel goes.")
        assertEquals(4 * CANCEL_VSIZE, shownCancelFee(), "The request does not carry the cancel of the row.")
    }

    /** #3810: after a fee edit, the cancel is priced from the edited rate: the Fast stop of 10 sat/vB. */
    @Config(qualifiers = "w411dp-h2000dp-port-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun afterAFeeEditTheCancelRowFollowsTheEditedRate() {
        openReviewWithCancel(rate = "10")

        assertTrue(shownPart(cancelRow(20)), "The cancel row does not follow the edited rate: ${compose.onRoot(useUnmergedTree = true).printToString()}")
        assertEquals(20 * CANCEL_VSIZE, shownCancelFee(), "The request does not carry the cancel of the row.")
    }

    /** Presses Show to Lensly and reads the fee of the request's cancel from the QR code: the coin it spends less its one output. */
    private fun shownCancelFee(): Long {
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Show to Lensly").performClick()
        // The crypto-psbt's payload is one CBOR byte string: the PSBT follows its head.
        val payload = compose.shownRequest().cborBytes
        val info = payload[0].toInt() and 0x1f
        val psbt = BtcPsbt.parse(payload.copyOfRange(1 + if (info < 24) 0 else 1 shl (info - 24), payload.size))
        val bytes = psbt.global.unknown.single { it.key == BtcCancelShape.KEY }.value.toByteArray()
        return BtcPsbt.spentOutputs(psbt).sumOf { checkNotNull(it).amount.sat } - Transaction.read(bytes).txOut.sumOf { it.amount.sat }
    }

    @Test
    fun aReviewForALenslyThatSignsNoCancelShowsNoCancelRow() {
        openReviewWithCancel(signsCancel = false)

        assertFalse(shownPart("Cancel Fee"), "A request with no cancel shows a cancel row.")
    }

    /** The fee of a cancel of the one coin, one legacy input to one output (192 vB), at [rate] sat/vB. */
    private fun cancelRow(rate: Long) = "up to ${btcText(rate * CANCEL_VSIZE)}"

    private fun openReviewWithCancel(rate: String? = null, signsCancel: Boolean = true) {
        showSend(openVaultWithBitcoinWallet(signsCancel = signsCancel))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0001")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rate?.let {
            openFeeSheet()
            rateField().performTextReplacement(it)
            closeFeeSheet()
            compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown("Show to Lensly") }
    }

    private fun openAmountPage(available: String) {
        showSend(openVaultWithBitcoinWallet())
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown(available) }
    }

    /** The Amount page planned at the fallback rate, with its fee sheet open, while the fee estimates are still being read. */
    private fun openFeeSheetBeforeTheEstimate(restoration: StateRestorationTester? = null) {
        showSend(openVaultWithBitcoinWallet(), restoration)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0001")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        openFeeSheet()
        assertEquals("2", sheetRate(), "The sheet opens at the fallback rate while the estimate is read.")
    }

    private fun shownPart(text: String): Boolean = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun openFeeSheet() {
        compose.onAllNodesWithText("Network Fee")[0].performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shown(SHEET_LINE) }
    }

    private fun closeFeeSheet() {
        // The sheet applies what its last composition holds, so the typed text is composed before Back.
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        Snapshot.sendApplyNotifications()
        compose.waitUntil(timeoutMillis = 10_000) { !shown(SHEET_LINE) }
    }

    /** The rate field of the open fee sheet: the last text field, after the amount. */
    private fun rateField() = compose.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().size - 1] }

    private fun sheetRate(): String = rateField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun continueToAmount() {
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun amountSats(): Long =
        BtcSendInput.amountSats(compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().config[SemanticsProperties.EditableText].text)

    @Test
    fun replaceSendStartsFromThePendingSendAndReviewsAReplacementOfItsCoins() {
        // #2764 T4 (frames redit-btc, rreview-btc): Replace Send opens prefilled from the pending send, keeps its coin, starts at the Fast stop raised to what
        // replaces it, and its review names the coins as the same as attempt 1. Another send's pending coins are never offered.
        val held = pendingCoin(40_000L)
        val other = pendingCoin(30_000L, seed = 0x3C)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held), OTHER_TXID to listOf(other)))
        stored = listOf(
            attemptSpending(held).copy(amount = BigInteger.valueOf(20_000L), recipient = account.receiveAddress(1)),
            // A later pending send of the account: the one a new send's fee sheet would offer, which a replacement of the first never takes.
            attemptSpending(other).copy(txid = OTHER_TXID, sentAtMs = 5L, amount = BigInteger.valueOf(10_000L), recipient = account.receiveAddress(2), sendId = "other-send"),
        )
        estimates.complete(mapOf(3 to 4.0))
        showSend(openVaultWithBitcoinWallet(), replaceSendId = "pending-send")
        compose.waitUntil(timeoutMillis = 10_000) { shown("Replace Your ${btcText(20_000L)} Send") }

        assertTrue(shown("The replacement spends the same coin as your send, so only one of the two can confirm. Change what you need."))
        // Fast is twice the 4 sat/vB estimate; the pending send paid 2 sat/vB, so 8 sat/vB replaces it.
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Fast · 8 sat/vB · was 2 sat/vB") }
        compose.onNodeWithText("Review Replacement").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Replace Your Send with ${btcText(20_000L)} to") }

        assertTrue(shown("1 Coin"), "The review does not spend the pending send's one coin.")
        assertTrue(shown("Same as attempt 1"), "The review does not say the coins are attempt 1's.")
        assertTrue(shownPart("Both are signed. Only one can confirm."), "The review does not say only one can confirm.")
        assertTrue(shown("Go Back"), "The replacement's way out is not Go Back.")
    }

    /** #3581, #3591: a replacement whose Address Book cannot be read warns on its review, and Show to Lensly stays off until the tick. */
    @Test
    fun aReplacementWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        val held = pendingCoin(40_000L)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held)))
        stored = listOf(attemptSpending(held).copy(amount = BigInteger.valueOf(20_000L), recipient = account.receiveAddress(1)))
        estimates.complete(mapOf(3 to 4.0))
        showSend(openVaultWithBitcoinWallet(bookUnread = true), replaceSendId = "pending-send")
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Fast · 8 sat/vB · was 2 sat/vB") }
        compose.onNodeWithText("Review Replacement").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Replace Your Send with ${btcText(20_000L)} to") }

        assertTrue(shown(BOOK_UNREAD), "The replacement's review does not say the Address Book could not be read.")
        // The replacement spends the send's held coin, so its own tick comes first; the Address Book tick is the one left.
        compose.onNodeWithText(COINS_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().size, "Show to Lensly is on before the tick.")
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * #3462: a send no provider holds any more (#3422): its coin is an unspent coin of the account that no pending transaction holds. Replace Send is
     * built only from the coins a pending attempt holds, so it says the send could not be prepared; Pending Send offers no Replace Send then.
     */
    @Test
    fun replaceOfASendWhoseCoinsNoPendingTransactionHoldsCannotBePrepared() {
        val coin = pendingCoin(40_000L)
        coins = BtcSpendable(listOf(coin), nextChangeIndex = 0)
        stored = listOf(attemptSpending(coin).copy(amount = BigInteger.valueOf(20_000L), recipient = account.receiveAddress(1)))
        estimates.complete(mapOf(3 to 4.0))
        showSend(openVaultWithBitcoinWallet(), replaceSendId = "pending-send")

        compose.waitUntil(timeoutMillis = 10_000) { shownPart(PREPARE_FAILED) }
        assertFalse(shown("Same Coins"), "A replacement was offered over coins no pending transaction holds.")
    }

    @Test
    fun aReplacementWhoseSendNoLongerHoldsItsCoinsIsNoLongerShownAsOne() {
        // The send's coin is read again at Review and is no longer pending (the send confirmed), while new coins could pay a plain send of the same
        // amount. Review refuses, and the page never shows that plain send as a replacement of the send's coins ("Same Coins").
        val held = pendingCoin(40_000L)
        coins = poolOf(700L, heldByPendingSend = true, pendingCoins = mapOf(PENDING_TXID to listOf(held)))
        stored = listOf(attemptSpending(held).copy(amount = BigInteger.valueOf(20_000L), recipient = account.receiveAddress(1)))
        estimates.complete(mapOf(3 to 4.0))
        showSend(openVaultWithBitcoinWallet(), replaceSendId = "pending-send")
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Fast · 8 sat/vB · was 2 sat/vB") }
        assertTrue(shown("Same Coins"))

        coins = poolOf(100_000L)
        compose.onNodeWithText("Review Replacement").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(PREPARE_FAILED) }
        // The page plans again from the new read off the main thread: let it settle before reading it.
        repeat(5) {
            Thread.sleep(200)
            compose.waitForIdle()
        }

        assertFalse(shownPart("Replace Your Send with"), "A replacement of coins that are no longer pending reached its review.")
        assertFalse(shown("Same Coins"), "A send of new coins is shown as a replacement of the send's coins.")
        assertFalse(shown("Review Replacement"), "A send of new coins can still be reviewed as a replacement.")
        assertTrue(shownPart(PREPARE_FAILED), "The page does not say why the replacement stopped.")
    }

    private fun showSend(wallet: OpenWallet, restoration: StateRestorationTester? = null, replaceSendId: String? = null) {
        goOnline()
        val content: @Composable () -> Unit = {
            LumenTheme {
                ClearAirTheme {
                    BtcSendRoute(
                        navController = rememberNavController(),
                        gate = wallet.gate,
                        walletId = wallet.walletId,
                        account = wallet.accountId,
                        mode = NetworkMode.TESTNET,
                        onLock = {},
                        readCoins = { if (readFails) throw IOException("unreachable") else coins },
                        readFeeEstimates = { estimates.await() },
                        readStoredAttempts = { stored },
                        replaceSendId = replaceSendId,
                        io = Dispatchers.Unconfined,
                        compute = Dispatchers.Unconfined,
                    )
                }
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    /**
     * One confirmed plain coin of [sats] at the account's receive address 0; with [heldByPendingSend], other coins are held by a pending send, and
     * [pendingCoins] are the coins each pending transaction holds, by its txid.
     */
    private fun poolOf(sats: Long, heldByPendingSend: Boolean = false, pendingCoins: Map<String, List<BtcCoin>> = emptyMap()): BtcSpendable {
        val funding = Transaction(
            version = 2,
            txIn = listOf(TxIn(OutPoint(TxHash(ByteVector32(ByteArray(32) { sats.toByte() })), 0L), ByteVector.empty, 0xFFFFFFFFL)),
            txOut = listOf(TxOut(Satoshi(sats), ByteVector(scriptOf(BtcNetwork.TESTNET4, account.receiveAddress(0))))),
            lockTime = 0L,
        )
        return BtcSpendable(
            listOf(BtcCoin(funding, 0, 0, 0)),
            nextChangeIndex = 0,
            heldByPendingSend = heldByPendingSend,
            pendingCoins = pendingCoins,
            states = mapOf((funding.txid.toString() to 0) to OrdState.PLAIN),
        )
    }

    @Test
    fun aReviewWithNoOpenVaultIsRefusedBeforeItPlans() {
        // #3226: a broadcast is stored in the vault the route's gate holds. A route whose gate holds no open vault refuses at Review and plans nothing.
        showSend(openVaultWithBitcoinWallet(attached = false))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0002")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart(PREPARE_FAILED) || shownPart("Send ${btcText(20_000L)} from") }

        assertTrue(shownPart(PREPARE_FAILED), "The Amount page says the send could not be prepared.")
        assertFalse(shownPart("Send ${btcText(20_000L)} from"), "Review opens for a send whose attempt has no open vault to be stored in.")
    }

    /**
     * The Review heading names the sending account, as Lumio's pairing names it, so the page promises only the amount, address and fee that Lensly
     * shows next, not its sentence (#3277).
     */
    @Test
    fun theReviewSaysLenslyShowsTheSameAmountAddressAndFeeNotTheSameSentence() {
        showSend(openVaultWithBitcoinWallet())
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0002")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Send ${btcText(20_000L)} from") }

        assertTrue(shown(SAME_AMOUNT), "The Review page does not say Lensly shows the same amount, address and fee.")
        assertFalse(shown(SAME_SENTENCE), "The page says Lensly shows this same sentence, which names the account.")
        assertFalse(shown(BOOK_UNREAD), "A review whose Address Book was read says it could not be read.")
    }

    /** An Address Book that cannot be read is not an empty one: the review warns that no lookalike check was made and waits for the tick (#3581). */
    @Test
    fun aReviewWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        showSend(openVaultWithBitcoinWallet(bookUnread = true))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(account.receiveAddress(1))
        continueToAmount()
        compose.waitUntil(timeoutMillis = 10_000) { shown("${btcText(100_000L)} available") }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("0.0002")
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Review") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { shownPart("Send ${btcText(20_000L)} from") }

        assertTrue(shown(BOOK_UNREAD), "The review does not say the Address Book could not be read.")
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(BOOK_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().size, "Show to Lensly is on while the Address Book warning is not ticked.")
    }

    /** A coin of [sats] at the account's receive address 0 that a pending send spends. */
    private fun pendingCoin(sats: Long, seed: Byte = 0x5A): BtcCoin {
        val funding = Transaction(
            version = 2,
            txIn = listOf(TxIn(OutPoint(TxHash(ByteVector32(ByteArray(32) { seed })), 0L), ByteVector.empty, 0xFFFFFFFFL)),
            txOut = listOf(TxOut(Satoshi(sats), ByteVector(scriptOf(BtcNetwork.TESTNET4, account.receiveAddress(0))))),
            lockTime = 0L,
        )
        return BtcCoin(funding, 0, 0, 0)
    }

    /** The attempt Lumio stored for the pending send [PENDING_TXID], which spends [coin]. */
    private fun attemptSpending(coin: BtcCoin, feeSats: Long = 282, vsize: Long = 141) = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = PENDING_TXID,
        plannedFee = BigInteger.valueOf(feeSats),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:testnet4",
        slot = AttemptSlot.Bitcoin(listOf(outpointOf(coin))),
        feeDetail = AttemptFeeDetail.Bitcoin(vsize),
        sendId = "pending-send",
    )

    /** The send pages need a connection to review, so the test reports one: Robolectric starts with no network. */
    private fun goOnline() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val network = checkNotNull(manager.activeNetwork)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType)
            .invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(network, internet)
    }

    private class OpenWallet(val gate: VaultGate, val walletId: String, val accountId: AccountId)

    /** A vault with one paired wallet that has the testnet4 Bitcoin account [account]. */
    private fun openVaultWithBitcoinWallet(attached: Boolean = true, bookUnread: Boolean = false, signsCancel: Boolean = false): OpenWallet {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        return runBlocking {
            assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
            val gate = testVaultGate(vault, attach = { if (attached) LumioVault(it, database) else null })
            val session = unlocked(vault.unlock(OPENER.toCharArray()))
            gate.adopt(session, gate.unlockEpoch())
            val payload = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"), PairFixtures.bitcoinAccount(account, "Bitcoin")))
            PairedWallets.save(session, roundTrip(payload).copy(signsCancel = signsCancel), nowMs = 100L)
            // A books record that does not parse: its version byte is one no Lumio writes.
            if (bookUnread) session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))
            val wallet = PairedWallets.list(session).single()
            OpenWallet(gate, wallet.id, AccountId.of(Networks.BTC_TESTNET4, account.receiveAddress(0)))
        }
    }

    private fun roundTrip(payload: PairingPayload): PairingPayload =
        PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null)))

    private fun unlocked(result: UnlockResult): VaultSession {
        assertIs<UnlockResult.Unlocked>(result)
        return result.session
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val READ_FAILED = "The Bitcoin network could not be read. Try again."
        const val PREPARE_FAILED = "The send could not be prepared. Try again."
        const val CANCEL_VSIZE = 192L
        const val SHEET_LINE = "Changes apply when you close this sheet."
        const val USE_MAX_SHORT = "The confirmed balance does not cover the fee."
        const val SAME_AMOUNT = "Lensly shows this same amount, address and fee next."
        const val SAME_SENTENCE = "Lensly shows this same sentence, address and fee next."
        // The words of #3581, written out so the test reads the screen, not the constants it checks.
        const val BOOK_UNREAD = "Lumio could not read your Address Book, so it could not check this address for a lookalike."
        const val BOOK_TICK = "I checked this address myself."
        val PENDING_TXID = "b".repeat(64)
        val OTHER_TXID = "c".repeat(64)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
