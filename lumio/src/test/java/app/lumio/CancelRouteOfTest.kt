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
import app.lumio.send.algorand.algorandPendingRouteOf
import app.lumio.transactions.PendingAttempt
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The cancel that each chain's Cancel This Send row opens (#2802): from the transaction page (EVM, Bitcoin), and from the Algorand sent screen. */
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
    }

    @Test
    fun aBitcoinTransactionPageOpensTheBitcoinCancelOfTheAccountThatSentTheAttempt() {
        val btc = NetworkId(Networks.BTC_MAINNET, testnet = false)
        // The page's row is a change address of the account; the attempt names the account by its first receive address.
        val sent = attempt.copy(account = "bc1qreceive0")

        assertEquals(LumioRoute.btcCancel("w1", AccountId.of(Networks.BTC_MAINNET, "bc1qreceive0"), "the-send"), cancelRouteOf("w1", tx(btc, "bc1qchange7"), sent, "the-send"))
        assertNull(cancelRouteOf("w1", tx(btc, "bc1qchange7"), attempt, "the-send"))
    }

    @Test
    fun aBitcoinTransactionPageOpensPendingSendOfTheAccountThatSentTheAttempt() {
        // #2764 T4: the Pending Send row of a Bitcoin page opens Bitcoin Pending Send, under the account the attempt names, not the page's row address.
        val btc = NetworkId(Networks.BTC_MAINNET, testnet = false)
        val sent = attempt.copy(account = "bc1qreceive0")
        val routeOf = pendingRouteOf("w1", tx(btc, "bc1qchange7"), sent)

        assertEquals(LumioRoute.btcPendingSend("w1", AccountId.of(Networks.BTC_MAINNET, "bc1qreceive0"), "the-send"), routeOf?.invoke("the-send"))
        assertNull(pendingRouteOf("w1", tx(btc, "bc1qchange7"), attempt), "A page whose attempt names no account opens a Pending Send of another account.")
        assertNull(pendingRouteOf("w1", tx(NetworkId(Networks.SOL_MAINNET, testnet = false), "So1ana"), sent))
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

    @Test
    fun anAlgorandTransactionPageOpensTheAlgorandCancelOfItsSendFromItsAccount() {
        val me = "VCMJKWOY" + "Q".repeat(44) + "UYBIJA"
        val route = cancelRouteOf("w1", tx(ALGORAND_TESTNET, me), attempt, "the-send")

        assertEquals(LumioRoute.algorandCancel("w1", AccountId.of(Networks.ALGO_TESTNET, me), "the-send"), route)
    }

    /** #2764 T6: the Pending Send row of an Algorand page and of the Algorand sent screen open Algorand Pending Send of the send, from its account. */
    @Test
    fun algorandPagesOpenAlgorandPendingSendOfTheirSend() {
        val me = "VCMJKWOY" + "Q".repeat(44) + "UYBIJA"
        val routeOf = pendingRouteOf("w1", tx(ALGORAND_TESTNET, me))

        assertEquals(LumioRoute.algorandPendingSend("w1", AccountId.of(Networks.ALGO_TESTNET, me), "the-send"), routeOf?.invoke("the-send"))
        val plan = AlgorandAssets.plan(AlgorandAssets.native, ALGORAND_TESTNET, funds, 1L, 0, ByteArray(32) { 9 }, ByteArray(32) { 8 }, BigInteger("1500000"), recipientOptedIn = true)
        assertEquals(LumioRoute.algorandPendingSend("w1", algoAccount, plan.sendId), algorandPendingRouteOf("w1", algoAccount, plan))
        val optIn = AlgorandAssets.plan(AlgorandAsset(10458941UL, "USDC", 6, null), ALGORAND_TESTNET, funds, 1L, 0, ByteArray(32) { 9 }, ByteArray(32) { 8 }, BigInteger.ONE, recipientOptedIn = false)
        assertNull(algorandPendingRouteOf("w1", algoAccount, optIn), "An opt-in opens a Pending Send that offers a cancel and a replacement of nothing.")
    }
}
