package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import app.lumio.evm.EvmAdvancedFields
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import app.lensly.core.wallet.AccountAddresses
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.core.wallet.HdWallet
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.pair.PairFixtures
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The fee stops of the EVM send: Slow halves the suggested priority fee and Fast doubles it, and the fee cap moves by the same amount, so the stop
 * reads back from the fields it sets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class NetworkFeeSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")

    /** A suggested send with a fee cap of 100 gwei and a priority fee of 2 gwei, a pending count of 7 and a confirmed count of 5. */
    private val suggested = PreparedSend(
        chain = chain,
        index = 0,
        from = AccountAddresses.addressAt(HdWallet(PairFixtures.seed).accountXpub(), 0),
        to = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        valueWei = BigInteger.TEN.pow(16),
        nonce = 7,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = gwei(100),
        maxPriorityFeePerGas = gwei(2),
        balanceWei = BigInteger.TEN.pow(18),
        confirmedNonce = 5,
    )

    @Test
    fun normalIsTheSuggestedFeesAsTheSheetShowsThem() {
        val fields = fieldsFor(suggested, FeeStop.Normal)

        assertEquals(EvmAdvanced.fieldsOf(suggested), fields)
    }

    @Test
    fun slowHalvesThePriorityFeeAndLowersTheCapByTheSameAmount() {
        val fields = fieldsFor(suggested, FeeStop.Slow)

        assertEquals("99", fields.maxFeeGwei)
        assertEquals("1", fields.maxPriorityGwei)
    }

    @Test
    fun fastDoublesThePriorityFeeAndRaisesTheCapByTheSameAmount() {
        val fields = fieldsFor(suggested, FeeStop.Fast)

        assertEquals("102", fields.maxFeeGwei)
        assertEquals("4", fields.maxPriorityGwei)
    }

    @Test
    fun eachStopReadsBackFromItsFields() {
        FeeStop.entries.forEach { stop ->
            assertEquals(stop, stopOf(suggested, fieldsFor(suggested, stop)))
        }
    }

    @Test
    fun aValueBetweenTheStopsReadsAsTheNearestOne() {
        val nearSlow = EvmAdvanced.fieldsOf(suggested).copy(maxPriorityGwei = "1.2")
        val nearFast = EvmAdvanced.fieldsOf(suggested).copy(maxPriorityGwei = "3.5")

        assertEquals(FeeStop.Slow, stopOf(suggested, nearSlow))
        assertEquals(FeeStop.Fast, stopOf(suggested, nearFast))
    }

    @Test
    fun aPriorityFeeThatIsNotANumberReadsAsNormal() {
        val typing = EvmAdvanced.fieldsOf(suggested).copy(maxPriorityGwei = "2.")

        assertEquals(FeeStop.Normal, stopOf(suggested, typing))
    }

    /** Advanced shows the gas limit, above the fee cap, whether or not the gas was estimated; with an estimate there is no no-estimate note. */
    @Test
    fun advancedShowsTheGasLimitField() {
        showSheet()

        val gasLimit = compose.onNodeWithText("Gas Limit").fetchSemanticsNode()
        val maxFee = compose.onNodeWithText("Max Fee per Gas").fetchSemanticsNode()
        assertTrue(gasLimit.positionInRoot.y < maxFee.positionInRoot.y)
        compose.onNode(hasSetTextAction() and hasText("21000")).assertExists()
        compose.onNodeWithText(NO_ESTIMATE_SHEET_NOTE).assertDoesNotExist()
    }

    @Test
    fun movingTheSliderKeepsTheGasLimit() {
        showSheet()
        compose.onNode(hasSetTextAction() and hasText("21000")).performTextReplacement("90000")

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }

        compose.onNode(hasSetTextAction() and hasText("4")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("90000")).assertExists()
        assertEquals("90000", fieldsFor(suggested, FeeStop.Fast, EvmAdvanced.fieldsOf(suggested).copy(gasLimit = "90000")).gasLimit)
    }

    /** Advanced opens with the Nonce field first, above the gas limit and the fees, prefilled with the pending count; the title names both. */
    @Test
    fun advancedShowsTheNonceFieldFirst() {
        showSheet()

        compose.onNodeWithText("Fee and Nonce").assertExists()
        compose.onNodeWithText("Network Fee").assertDoesNotExist()
        val nonce = compose.onNodeWithText("Nonce").fetchSemanticsNode().positionInRoot.y
        val gasLimit = compose.onNodeWithText("Gas Limit").fetchSemanticsNode().positionInRoot.y
        val maxFee = compose.onNodeWithText("Max Fee per Gas").fetchSemanticsNode().positionInRoot.y
        val priority = compose.onNodeWithText("Priority Fee").fetchSemanticsNode().positionInRoot.y
        assertTrue(nonce < gasLimit && gasLimit < maxFee && maxFee < priority)
        compose.onNode(hasSetTextAction() and hasText("7")).assertExists()
    }

    @Test
    fun movingTheSliderKeepsTheTypedNonce() {
        showSheet()
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("9")

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }

        compose.onNode(hasSetTextAction() and hasText("1")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("9")).assertExists()
        // The warning of the typed nonce shows where the sheet shows its fee warnings.
        compose.onNodeWithText("Nonces 7 to 8 are not used yet. This send can wait until they are.").assertExists()
        val typed: EvmAdvancedFields = EvmAdvanced.fieldsOf(suggested).copy(nonce = "9")
        assertEquals("9", fieldsFor(suggested, FeeStop.Fast, typed).nonce)
    }

    @Test
    fun aRefusedNonceIsDroppedWhenTheSheetCloses() {
        val applied = mutableListOf<PreparedSend>()
        var closed = false
        showSheet(onApply = { applied += it }, onClose = { closed = true })
        compose.onNode(hasSetTextAction() and hasText("7")).performTextReplacement("4")

        compose.onNodeWithText("Nonce 4 is already used by a confirmed transaction. Use 5 or more.").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertTrue(closed)
        assertEquals(emptyList<PreparedSend>(), applied)
    }

    /** The approved frame us-sheet-eth starts the sheet 112 dp below the screen's top, runs it to the bottom, and sets the title 26 dp below its top edge. */
    @Test
    fun theSheetSpansFromTheFramesTopToTheBottom() {
        showSheet()
        compose.waitForIdle()

        val sheet = compose.onNodeWithTag("clearAirSheet").getUnclippedBoundsInRoot()
        assertEquals(112f, sheet.top.value, 0.5f)
        assertEquals(740f, sheet.bottom.value, 0.5f)
        val title = compose.onNodeWithText("Fee and Nonce").getUnclippedBoundsInRoot()
        assertEquals(sheet.top.value + 26f, title.top.value, 0.5f)
    }

    private fun showSheet(onApply: (PreparedSend) -> Unit = {}, onClose: () -> Unit = {}) {
        compose.setContent {
            ClearAirTheme {
                SendFeeSheet(visible = true, suggested = suggested, current = suggested, timing = "Arrives in about 1 second", initiallyAdvanced = true, onApply = onApply, onClose = onClose)
            }
        }
    }

    private fun gwei(value: Long): BigInteger = BigInteger.valueOf(value).multiply(BigInteger.TEN.pow(9))
}
