package app.lumio.transactions

import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptOfTx
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmChain
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/**
 * The figures that a pending transaction's card and rows show, read from its stored attempt: its number, its send's count, its max fee, its gwei, and the send
 * and account its cancel opens with.
 */
class PendingAttemptTest {
    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val network = NetworkId(Networks.evm(1), testnet = false)

    /** A 21,000 gas attempt at 2.4 gwei, whose planned fee is 0.0000504 ETH. */
    private fun attempt(index: Int, maxFeePerGas: BigInteger?) = SendAttempt(
        index = index,
        kind = AttemptKind.SEND,
        txid = "0x" + "01".repeat(32),
        plannedFee = BigInteger.valueOf(21_000L) * BigInteger.valueOf(2_400_000_000L),
        sentAtMs = 1_000L,
        status = AttemptStatus.PENDING,
        chain = "ethereum",
        slot = AttemptSlot.Evm(7),
        maxFeePerGas = maxFeePerGas,
    )

    @Test
    fun theOnlyAttemptOfASendIsAttemptOneWithItsFeeInEthAndGwei() {
        val page = pendingAttemptOf(AttemptOfTx(attempt(0, BigInteger.valueOf(2_400_000_000L)), attempts = 1), network, chain.symbol)

        assertEquals(PendingAttempt(number = 1, attempts = 1, maxFee = "0.0000504 ETH", gwei = "2.4"), page)
    }

    @Test
    fun aLaterAttemptNamesItsOwnNumberAndTheCountOfItsSend() {
        val page = pendingAttemptOf(AttemptOfTx(attempt(2, maxFeePerGas = null), attempts = 3), network, chain.symbol)

        assertEquals(PendingAttempt(number = 3, attempts = 3, maxFee = "0.0000504 ETH", gwei = null), page)
    }

    private fun tx(network: NetworkId, direction: TxDirection = TxDirection.OUT, status: TxStatus = TxStatus.PENDING) = LumioTx(
        id = "pending",
        network = network,
        account = "account",
        hash = "0x" + "01".repeat(32),
        timestampMs = 0L,
        asset = TxAsset(contract = null, symbol = "X", name = "X", decimals = 18),
        amount = BigInteger.ONE,
        direction = direction,
        fee = null,
        counterparty = null,
        status = status,
        confirmations = 0L,
        inputData = null,
        memo = null,
    )

    private val found = AttemptOfTx(attempt(0, BigInteger.valueOf(2_400_000_000L)), attempts = 1)

    @Test
    fun theAttemptShowsOnASentOrSelfPendingEvmOrBitcoinPage() {
        val btc = NetworkId(Networks.BTC_MAINNET, testnet = false)
        assertEquals("0.0000504 ETH", pageAttemptOf(tx(network), chain, found)?.maxFee)
        assertEquals("0.0000504 ETH", pageAttemptOf(tx(network, TxDirection.SELF), chain, found)?.maxFee)
        assertEquals("BTC", pageAttemptOf(tx(btc), null, found)?.maxFee?.substringAfter(' '))
    }

    @Test
    fun noAttemptShowsOnAnotherChainAConfirmedPageAReceivedPageOrACancelsOwnPage() {
        assertNull(pageAttemptOf(tx(NetworkId(Networks.SOL_MAINNET, testnet = false)), null, found))
        assertNull(pageAttemptOf(tx(network, status = TxStatus.CONFIRMED), chain, found))
        // A send from another account, maybe of another wallet: its cancel is not this page's to open.
        assertNull(pageAttemptOf(tx(network, TxDirection.IN), chain, found))
        // The cancel's own page: nothing is left to cancel.
        assertNull(pageAttemptOf(tx(network), chain, found.copy(attempt = found.attempt.copy(kind = AttemptKind.CANCEL))))
    }

    @Test
    fun aBitcoinAttemptShowsItsFeeInBtcAndKeepsItsSendAndAccountForTheCancel() {
        val btc = NetworkId(Networks.BTC_MAINNET, testnet = false)
        val attempt = SendAttempt(
            index = 2,
            kind = AttemptKind.REPLACE,
            txid = "53ab6592" + "0".repeat(48) + "6015ba4c",
            plannedFee = BigInteger.valueOf(1_974L),
            sentAtMs = 1_000L,
            status = AttemptStatus.PENDING,
            chain = "bitcoin",
            slot = AttemptSlot.Bitcoin(listOf("aa".repeat(32) + ":0")),
            sendId = "the-send",
            account = "bc1qk3account0",
        )

        val page = pendingAttemptOf(AttemptOfTx(attempt, attempts = 3), btc, "BTC")

        assertEquals(PendingAttempt(number = 3, attempts = 3, maxFee = "0.00001974 BTC", gwei = null, sendId = "the-send", account = "bc1qk3account0"), page)
    }

    private fun algoAttempt(kind: AttemptKind = AttemptKind.SEND) = SendAttempt(
        index = 0, kind = kind, txid = "T".repeat(52), plannedFee = BigInteger.valueOf(1_000L), sentAtMs = 1_000L, status = AttemptStatus.PENDING,
        chain = "algorand", slot = AttemptSlot.Algorand(lease = null, firstValid = 1L, lastValid = 1_001L), sendId = "the-algo-send",
    )

    private fun algoTx(asset: TxAsset, amount: Long, direction: TxDirection) = LumioTx(
        id = "algo", network = app.lumio.data.provider.algorand.ALGORAND_MAINNET, account = "ME", hash = "T".repeat(52), timestampMs = 0L, asset = asset,
        amount = BigInteger.valueOf(amount), direction = direction, fee = null, counterparty = null, status = TxStatus.PENDING, confirmations = 0L,
        inputData = null, memo = null,
    )

    @Test
    fun aPendingAlgorandSendShowsItsCardWithItsFeeInAlgo() {
        val page = pageAttemptOf(algoTx(app.lumio.data.tx.ALGO_ASSET, 250_000_000L, TxDirection.OUT), null, AttemptOfTx(algoAttempt(), attempts = 1))

        assertEquals(PendingAttempt(number = 1, attempts = 1, maxFee = "0.001 ALGO", gwei = null, sendId = "the-algo-send", account = page?.account), page)
    }

    @Test
    fun aPendingAlgorandOptInOrCancelShowsNoCard() {
        val usdc = TxAsset(contract = "31566704", symbol = "USDC", name = "USDC", decimals = 6)
        assertNull(pageAttemptOf(algoTx(usdc, 0L, TxDirection.SELF), null, AttemptOfTx(algoAttempt(), attempts = 1)))
        assertNull(pageAttemptOf(algoTx(app.lumio.data.tx.ALGO_ASSET, 0L, TxDirection.SELF), null, AttemptOfTx(algoAttempt(AttemptKind.CANCEL), attempts = 2)))
    }
}
