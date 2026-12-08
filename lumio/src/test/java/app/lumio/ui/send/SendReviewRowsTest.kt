package app.lumio.ui.send

import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.reviewRows
import app.lumio.tokens.Token
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Review rows of an EVM send always name the nonce the send uses, after the fee rows and before the network (#1894). */
class SendReviewRowsTest {
    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val usdc = Token(10143L, "0xf817257fed379853cde0fa4f97ab987181b1e5ea", "USDC", "USD Coin", 6)

    private fun send(token: Token?) = PreparedSend(
        chain = chain,
        index = 0,
        from = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        to = "0xdbF03B407c01E7cD3CBea99509d93f8DDDC8C6FB",
        valueWei = BigInteger.valueOf(12_500_000L),
        nonce = 7L,
        gasLimit = BigInteger.valueOf(65_000L),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.ONE,
        balanceWei = BigInteger.TEN.pow(18),
        token = token,
        tokenBalance = token?.let { BigInteger.valueOf(100_000_000L) },
    )

    @Test
    fun aNativeSendShowsItsNonce() {
        val rows = reviewRows(send(null), "PulsarNova")

        assertEquals("7", rows.single { it.label == "Nonce" }.value)
        assertEquals(listOf("Amount", "Max Fee", "Total at Most", "Nonce", "Network", "From"), rows.map { it.label })
    }

    @Test
    fun aTokenSendShowsItsNonce() {
        val rows = reviewRows(send(usdc), "PulsarNova")

        assertEquals("7", rows.single { it.label == "Nonce" }.value)
        assertEquals(listOf("Amount", "Max Fee", "Nonce", "Network", "From"), rows.map { it.label }.take(5))
    }
}
