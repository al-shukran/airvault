package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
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

    /** A suggested send with a fee cap of 100 gwei and a priority fee of 2 gwei. */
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
        assertEquals("90000", fieldsFor(suggested, FeeStop.Fast, "90000").gasLimit)
    }

    private fun showSheet() {
        compose.setContent {
            ClearAirTheme {
                SendFeeSheet(visible = true, suggested = suggested, current = suggested, timing = "Arrives in about 1 second", initiallyAdvanced = true, onApply = {}, onClose = {})
            }
        }
    }

    private fun gwei(value: Long): BigInteger = BigInteger.valueOf(value).multiply(BigInteger.TEN.pow(9))
}
