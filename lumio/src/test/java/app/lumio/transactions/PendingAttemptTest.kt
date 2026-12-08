package app.lumio.transactions

import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptOfTx
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.evm.EvmChain
import java.math.BigInteger
import kotlin.test.assertEquals
import org.junit.Test

/** The figures that a pending transaction's card and rows show, read from its stored attempt: its number, its send's count, its max fee and its gwei. */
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
        val page = pendingAttemptOf(AttemptOfTx(attempt(0, BigInteger.valueOf(2_400_000_000L)), attempts = 1), network, chain)

        assertEquals(PendingAttempt(number = 1, attempts = 1, maxFee = "0.0000504 ETH", gwei = "2.4"), page)
    }

    @Test
    fun aLaterAttemptNamesItsOwnNumberAndTheCountOfItsSend() {
        val page = pendingAttemptOf(AttemptOfTx(attempt(2, maxFeePerGas = null), attempts = 3), network, chain)

        assertEquals(PendingAttempt(number = 3, attempts = 3, maxFee = "0.0000504 ETH", gwei = null), page)
    }
}
