package app.lumio.ui.send

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.PreparedSend
import app.lumio.evmFeeConfirm
import app.lumio.send.FeeCheck
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The EVM send review needs the tick "I checked the fee." before Show to Lensly when the Max Fee is above a tenth of the native balance, or, on a native
 * send, above the amount (#1895). An ordinary fee shows no tick, and a changed fee clears it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendReviewFeeTickTest {
    @get:Rule
    val compose = createComposeRule()

    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, false, null)
    private val gwei = BigInteger.TEN.pow(9)
    private val eth = BigInteger.TEN.pow(18)

    /** A native send of [value] wei at 21,000 gas and [maxFeeGwei] gwei per gas, from an account holding [balance] wei. */
    private fun send(value: BigInteger, maxFeeGwei: Long, balance: BigInteger = eth) = PreparedSend(
        chain, 0, "0x9858EfFD232B4033E47d90003D41EC34EcaEda94", "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2", value, 7,
        BigInteger.valueOf(21_000), gwei * BigInteger.valueOf(maxFeeGwei), gwei, balance,
    )

    /** Fee 0.0021 ETH on a send of 0.001 ETH: above the amount. */
    private val highFee = send(BigInteger.TEN.pow(15), 100)

    /** Fee 0.00021 ETH on a send of 0.01 ETH from 1 ETH: below both limits. */
    private val ordinary = send(BigInteger.TEN.pow(16), 10)

    @Test
    fun aHighFeeNamesTheFeeAndTheAmount() {
        val confirm = evmFeeConfirm(highFee, null) {}!!

        assertEquals("The fee can be up to 0.0021 ETH. That is more than the 0.001 ETH you send.", confirm.text)
        assertEquals(FeeCheck.TICK, confirm.tick)
        assertFalse(confirm.ticked)
    }

    @Test
    fun theReviewIsHeldUntilTheFeeIsTicked() {
        compose.setContent {
            ClearAirTheme {
                var tickedFor by remember { mutableStateOf<PreparedSend?>(null) }
                review(listOfNotNull(evmFeeConfirm(highFee, tickedFor) { tickedFor = if (it) highFee else null }))
            }
        }
        compose.onNodeWithText("Show to Lensly").assertIsNotEnabled()
        compose.onNodeWithText(FeeCheck.HINT).assertExists()

        compose.onNodeWithText(FeeCheck.TICK).performScrollTo().performClick()

        compose.onNodeWithText("Show to Lensly").assertIsEnabled()
        compose.onAllNodesWithText(FeeCheck.HINT).assertCountEquals(0)
    }

    @Test
    fun anOrdinaryFeeShowsNoTick() {
        assertNull(evmFeeConfirm(ordinary, null) {})
        compose.setContent { ClearAirTheme { review(listOfNotNull(evmFeeConfirm(ordinary, null) {})) } }

        compose.onAllNodesWithText(FeeCheck.TICK).assertCountEquals(0)
        compose.onNodeWithText("Show to Lensly").assertIsEnabled()
    }

    @Test
    fun aChangedFeeClearsTheTick() {
        assertTrue(evmFeeConfirm(highFee, highFee) {}!!.ticked)

        val changed = highFee.withFees(highFee.nonce, highFee.gasLimit, gwei * BigInteger.valueOf(120), highFee.maxPriorityFeePerGas)

        assertFalse(evmFeeConfirm(changed, highFee) {}!!.ticked)
    }

    @Test
    fun theFeeAndTheOwnPendingSendNeedEveryBoxTicked() {
        compose.setContent {
            ClearAirTheme {
                var ownTicked by remember { mutableStateOf(false) }
                var tickedFor by remember { mutableStateOf<PreparedSend?>(null) }
                review(
                    listOfNotNull(
                        SendConfirm(EvmOwnPending.warning(7L), EvmOwnPending.TICK, EvmOwnPending.HINT, ownTicked) { ownTicked = it },
                        evmFeeConfirm(highFee, tickedFor) { tickedFor = if (it) highFee else null },
                    ),
                )
            }
        }
        compose.onNodeWithText(FeeCheck.TICK).performScrollTo().performClick()
        compose.onNodeWithText("Show to Lensly").assertIsNotEnabled()

        compose.onNodeWithText(EvmOwnPending.TICK).performScrollTo().performClick()
        compose.onNodeWithText("Show to Lensly").assertIsEnabled()
    }

    @Test
    fun aTokenSendIsCheckedAgainstTheBalanceOnly() {
        val token = app.lumio.tokens.Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
        fun tokenSend(balance: BigInteger) = PreparedSend(
            chain, 0, "0x9858EfFD232B4033E47d90003D41EC34EcaEda94", "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2", BigInteger.ONE, 7,
            BigInteger.valueOf(100_000), gwei * BigInteger.valueOf(10), gwei, balance, token, BigInteger.TEN,
        )
        // The fee is 0.001 ETH: far above the 1 base unit of USDC sent, but a token amount is not compared with it.
        assertNull(evmFeeConfirm(tokenSend(BigInteger.TEN.pow(16)), null) {})
        assertEquals(
            "The fee can be up to 0.001 ETH. That is 10% of your ETH balance.",
            evmFeeConfirm(tokenSend(BigInteger.TEN.pow(16) - BigInteger.ONE), null) {}!!.text,
        )
    }

    @androidx.compose.runtime.Composable
    private fun review(confirms: List<SendConfirm>) {
        SendReviewPage(
            heading = AnnotatedString("Send 0.001 ETH from Account 1 to FelixStone?"),
            toTitle = "FelixStone",
            toDetail = "Your account · Air 1",
            toAddress = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2",
            validLine = "Address is valid on Ethereum",
            firstTime = null,
            rows = emptyList(),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Send",
            offline = null,
            onBack = {},
            onLock = {},
            confirms = confirms,
        )
    }
}
