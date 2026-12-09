package app.lumio.demo

import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.AddressTxHistory
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.provider.ApprovalLogs
import app.lumio.data.provider.GasFees
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.Http
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.NativePrice
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.TxByHash
import app.lumio.data.provider.TxReceipt
import app.lumio.data.provider.explorer.ExplorerTx
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.transfersOf
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo provider answers with the values of the mockups, and with the fault that its profile asks for. */
class DemoProviderTest {
    private val http = Http(OkHttpClient())
    private val ethereum = NetworkId(Networks.evm(1), testnet = false)
    private val monad = NetworkId(Networks.evm(10143), testnet = true)
    private fun provider(profile: DemoProfile) = DemoProvider { profile }
    private fun <T> run(profile: DemoProfile, req: app.lumio.data.provider.Request<T>): T =
        runBlocking { provider(profile).execute(req, ProviderConfig(), http) }

    @Test
    fun pulsarNovaHoldsElevenEthOnMainnetAndTwelveAndAHalfMonOnTestnet() {
        val address = DemoFixtures.evmAddresses[0]
        assertEquals(BigInteger.TEN.pow(18) * BigInteger.valueOf(11), run(DemoProfile.FULL, NativeBalance(ethereum, address)))
        assertEquals(BigInteger.TEN.pow(17) * BigInteger.valueOf(125), run(DemoProfile.FULL, NativeBalance(monad, address)))
    }

    @Test
    fun theEmptyProfileHoldsNothingOnMainnetButKeepsTheTestFunds() {
        val address = DemoFixtures.evmAddresses[0]
        assertEquals(BigInteger.ZERO, run(DemoProfile.EMPTY, NativeBalance(ethereum, address)))
        assertTrue(run(DemoProfile.EMPTY, NativeBalance(monad, address)).signum() > 0)
    }

    @Test
    fun pricesAreTheMockupValues() {
        assertEquals(DemoFixtures.ETH_USD, run(DemoProfile.FULL, NativePrice(ethereum)).usd, 0.0)
    }

    @Test
    fun theFeeQuoteGivesAMaxFeeOfAboutThreeAndAHalfThousandthsOfAMon() {
        val quote = run(DemoProfile.FULL, GasFees(monad))
        val maxFeePerGas = quote.baseFee * BigInteger.TWO + quote.priorityFee
        assertEquals(BigInteger.valueOf(3_399_900_000_000_000L), maxFeePerGas * BigInteger.valueOf(21_000))
    }

    /** #3071: each demo history row's receipt is in the row's block, a token row's holds its transfer, and the head settles them, so demo history is confirmed. */
    @Test
    fun eachDemoHistoryRowHasAReceiptInItsBlockThatSettlesIt() {
        val rows = run(DemoProfile.FULL, AddressTxHistory(ethereum, DemoFixtures.evmAddresses[0], 1, 20))
        val head = run(DemoProfile.FULL, HeadBlock(ethereum))
        assertTrue(rows.any { it is ExplorerTx.Token })
        for (row in rows) {
            val receipt = run(DemoProfile.FULL, TxReceipt(ethereum, row.hash))!!
            assertEquals(row.blockNumber, receipt.blockNumber)
            assertEquals(row.blockHash, receipt.blockHash)
            if (row is ExplorerTx.Token) assertTrue(receipt.transfersOf(row.contract, row.from, row.to!!, row.amount) > row.ordinal)
            if (row is ExplorerTx.Normal) assertEquals(EvmTx(row.from, row.to, row.valueWei), run(DemoProfile.FULL, TxByHash(ethereum, row.hash)))
            assertTrue(head - row.blockNumber >= TxStore.finalityOf(ethereum))
        }
    }

    /** #2762 T2: demo mode answers the Approval event read, with no event, and its fault profiles fail it. */
    @Test
    fun theDemoAnswersTheApprovalReadWithNoEvent() {
        val read = ApprovalLogs(ethereum, listOf(DemoFixtures.USDC_ETHEREUM), listOf(DemoFixtures.evmAddresses[0]), 0, run(DemoProfile.FULL, HeadBlock(ethereum)))
        assertEquals(emptyList<ApprovalLog>(), run(DemoProfile.FULL, read))
        assertThrows(ProviderError.Fatal::class.java) { run(DemoProfile.ERROR, read) }
    }

    @Test
    fun theFaultProfilesFail() {
        assertThrows(IOException::class.java) { run(DemoProfile.OFFLINE, NativePrice(ethereum)) }
        assertThrows(ProviderError.Fatal::class.java) { run(DemoProfile.ERROR, NativePrice(ethereum)) }
    }
}
