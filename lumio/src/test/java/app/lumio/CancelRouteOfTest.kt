package app.lumio

import app.airvault.core.model.AccountId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.send.algorand.AlgorandAsset
import app.lumio.send.algorand.AlgorandAssets
import app.lumio.send.algorand.AlgorandFunds
import app.lumio.send.algorand.algorandCancelRouteOf
import app.lumio.transactions.PendingAttempt
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The cancel that each chain's Cancel This Send row opens (#2802): from the transaction page, and from the Algorand sent screen. */
class CancelRouteOfTest {
    private val attempt = PendingAttempt(number = 1, attempts = 1, maxFee = "0.0000504 ETH", gwei = "2.4", sendId = "the-send")

    private fun tx(network: NetworkId, account: String) = LumioTx(
        id = "pending",
        network = network,
        account = account,
        hash = "0x" + "9".repeat(64),
        timestampMs = 0L,
        asset = TxAsset(contract = null, symbol = "X", name = "X", decimals = 18),
        amount = BigInteger.ONE,
        direction = TxDirection.OUT,
        fee = null,
        counterparty = null,
        status = TxStatus.PENDING,
        confirmations = 0L,
        inputData = null,
        memo = null,
    )

    @Test
    fun anEvmTransactionPageOpensTheEvmCancelOfItsSendOnItsChain() {
        val me = "0x9858effd232b4033e47d90003d41ec34ecaeda94"
        val route = cancelRouteOf("w1", tx(NetworkId(Networks.evm(10), testnet = false), me), attempt, "the-send")

        assertEquals(LumioRoute.cancel("w1", AccountId.of(Networks.evm(10), "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"), 10L, "the-send"), route)
    }

    @Test
    fun aTransactionPageOfAChainWithNoCancelOpensNothing() {
        assertNull(cancelRouteOf("w1", tx(NetworkId(Networks.SOL_MAINNET, testnet = false), "So1ana"), attempt, "the-send"))
        assertNull(cancelRouteOf("w1", tx(NetworkId(Networks.BTC_MAINNET, testnet = false), "bc1qaccount"), attempt, "the-send"))
    }

    private val funds = AlgorandFunds(
        balance = BigInteger.valueOf(10_000_000L),
        params = AlgorandSuggestedParams(genesisId = "testnet-v1.0", genesisHash = ByteArray(32) { 1 }, lastRound = 50_000_000L, feePerByte = 0L, minFee = 1_000L),
    )
    private val algoAccount = AccountId.of(Networks.ALGO_MAINNET, "ALGOACCOUNT")

    @Test
    fun theAlgorandSentScreenOpensTheAlgorandCancelOfItsSend() {
        val plan = AlgorandAssets.plan(AlgorandAssets.native, ALGORAND_TESTNET, funds, 1L, 0, ByteArray(32) { 9 }, ByteArray(32) { 8 }, BigInteger("1500000"), recipientOptedIn = true)

        assertEquals(LumioRoute.algorandCancel("w1", algoAccount, plan.sendId), algorandCancelRouteOf("w1", algoAccount, plan))
    }

    @Test
    fun theAlgorandSentScreenOfAnOptInOpensNoCancel() {
        val optIn = AlgorandAssets.plan(AlgorandAsset(10458941UL, "USDC", 6, null), ALGORAND_TESTNET, funds, 1L, 0, ByteArray(32) { 9 }, ByteArray(32) { 8 }, BigInteger.ONE, recipientOptedIn = false)

        assertNull(algorandCancelRouteOf("w1", algoAccount, optIn))
    }
}
