package app.lumio.ui.send

import androidx.compose.ui.text.AnnotatedString
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.reviewHeading
import app.lumio.reviewRows
import app.lumio.tokens.Token
import java.math.BigInteger
import java.text.Bidi
import org.junit.Assert.assertEquals
import org.junit.Test

/** A token symbol the contract chose cannot reorder the send review: the heading and the Amount row show it as plain text (#3080). */
class SendReviewSymbolTest {
    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")

    // A right-to-left override (RLO) after the symbol would show the rest of the heading backwards.
    private val spoof = Token(10143L, "0x1f9840a85d5af5bf1d1762f925bdaddc4201f984", "USDC\u202E", "USD Coin", 6)

    private val send = PreparedSend(
        chain = chain,
        index = 0,
        from = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        to = "0xdbF03B407c01E7cD3CBea99509d93f8DDDC8C6FB",
        valueWei = BigInteger.valueOf(1_500_000L),
        nonce = 7L,
        gasLimit = BigInteger.valueOf(65_000L),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.ONE,
        balanceWei = BigInteger.TEN.pow(18),
        token = spoof,
        tokenBalance = BigInteger.valueOf(100_000_000L),
    )

    @Test
    fun aSymbolCannotReorderTheReviewHeading() {
        val heading = reviewHeading(send, "Main", AnnotatedString("0x1234")).text

        assertEquals("Send 1.5 USDC from \u2068Main\u2069 to 0x1234?", heading)
        assertEquals(0, Bidi(heading, Bidi.DIRECTION_LEFT_TO_RIGHT).getLevelAt(heading.indexOf("from")))
    }

    @Test
    fun aSymbolCannotReorderTheAmountRow() {
        assertEquals("1.5 USDC", reviewRows(send, "Main").single { it.label == "Amount" }.value)
    }
}
