package app.lumio.ui.send

import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.reviewRows
import app.lumio.tokens.Token
import java.math.BigInteger
import java.text.Bidi
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Review rows of an EVM send always name the nonce the send uses, after the fee rows and before the network (#1894). A token that is not in the bundled
 * list adds its symbol marked as not verified, its contract and its base units after the amount (#1896).
 */
class SendReviewRowsTest {
    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val usdc = Token(10143L, "0xf817257fed379853cde0fa4f97ab987181b1e5ea", "USDC", "USD Coin", 6)

    private val tkn = Token(10143L, "0x1f9840a85d5af5bf1d1762f925bdaddc4201f984", "TKN", "Token", 6)
    private val bundled = listOf(usdc)

    private fun send(token: Token?, value: Long = 12_500_000L) = PreparedSend(
        chain = chain,
        index = 0,
        from = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        to = "0xdbF03B407c01E7cD3CBea99509d93f8DDDC8C6FB",
        valueWei = BigInteger.valueOf(value),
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
        val rows = reviewRows(send(usdc), "PulsarNova", bundled = bundled)

        assertEquals("7", rows.single { it.label == "Nonce" }.value)
        assertEquals(listOf("Amount", "Max Fee", "Nonce", "Network", "From"), rows.map { it.label }.take(5))
    }

    @Test
    fun aCustomTokenShowsItsTokenContractAndBaseUnits() {
        val rows = reviewRows(send(tkn, value = 1_500_000L), "PulsarNova", bundled = bundled)

        assertEquals("1.5 TKN", rows.single { it.label == "Amount" }.value)
        assertEquals(listOf("Amount", "Token", "Contract", "Base Units", "Max Fee", "Nonce", "Network", "From"), rows.map { it.label })
        assertEquals("\u2068TKN\u2069 · custom token, not verified", rows.single { it.label == "Token" }.value)
        assertEquals("0x1f98 40a8 5d5a f5bf 1d17 62f9 25bd addc 4201 f984", rows.single { it.label == "Contract" }.value)
        assertEquals("1500000 (6 decimals, as the network reports)", rows.single { it.label == "Base Units" }.value)
    }

    @Test
    fun aCustomTokenWithAListedSymbolIsStillMarked() {
        val fake = usdc.copy(contract = tkn.contract)

        val rows = reviewRows(send(fake), "PulsarNova", bundled = bundled)

        assertEquals(listOf("Amount", "Token", "Contract", "Base Units"), rows.map { it.label }.take(4))
        assertEquals("\u2068USDC\u2069 · custom token, not verified", rows.single { it.label == "Token" }.value)
        assertEquals("0x1f98 40a8 5d5a f5bf 1d17 62f9 25bd addc 4201 f984", rows.single { it.label == "Contract" }.value)
    }

    @Test
    fun aBundledTokenShowsNoCustomRows() {
        val rows = reviewRows(send(usdc), "PulsarNova", bundled = bundled)

        assertEquals(listOf("Amount", "Max Fee", "Nonce", "Network", "From"), rows.map { it.label })
    }

    @Test
    fun aTokenIsMarkedWhenTheCallerNamesNoBundledList() {
        assertEquals(listOf("Amount", "Token", "Contract", "Base Units"), reviewRows(send(usdc), "PulsarNova").map { it.label }.take(4))
    }

    @Test
    fun aSymbolCannotReorderTheCustomTokenMark() {
        // A symbol that closes the isolate early (PDI) and opens a right-to-left override (RLO) would show "custom token, not verified" backwards.
        val spoof = tkn.copy(symbol = "USDC\u2069\u202E")

        val value = reviewRows(send(spoof), "PulsarNova", bundled = bundled).single { it.label == "Token" }.value

        assertEquals("\u2068USDC\u2069 · custom token, not verified", value)
        assertEquals(0, Bidi(value, Bidi.DIRECTION_LEFT_TO_RIGHT).getLevelAt(value.indexOf("custom")))
    }
}
