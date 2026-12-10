package app.lumio.approvals

import app.lumio.data.provider.EvmReceipt
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendKind
import app.lumio.send.Landing
import app.lumio.tokens.Token
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The watch of a sent revoke (#2762 T6): a receipt alone never says Revoked. Only an allowance read of 0, from an endpoint that holds the receipt's
 * block, does; a failed read says the allowance is not checked yet and keeps the watch reading, and a read above 0 says the approval is still open. A
 * failed receipt is a revert, and a revoke whose nonce another transaction used is dropped, as a send's watch decides it.
 */
class RevokeLandingTest {
    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val usdt = Token(1L, "0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", "Tether USD", 6)
    private val owner = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val spender = "0x1111111111111111111111111111111111111111"
    private val hash = "0x" + "ab".repeat(32)
    private val send = PreparedSend(
        chain = chain,
        index = 0,
        from = owner,
        to = spender,
        valueWei = BigInteger.ZERO,
        nonce = 7,
        gasLimit = BigInteger.valueOf(69_000),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
        token = usdt,
        kind = SendKind.REVOKE,
    )

    private class Reads(
        var confirmed: Long = 7,
        var receipt: EvmReceipt? = null,
        var allowance: () -> BigInteger = { throw IOException("down") },
        var head: () -> Long = { 130 },
        var permit2: () -> BigInteger = { error("Only a Permit2 revoke reads Permit2.") },
    ) : RevokeReads {
        val minBlocks = mutableListOf<Long>()
        var receiptReads = 0

        override suspend fun confirmedNonce(chain: EvmChain, owner: String): Long = confirmed

        override suspend fun receipt(chain: EvmChain, hash: String): EvmReceipt? {
            receiptReads++
            return receipt
        }

        override suspend fun head(chain: EvmChain): Long = head()

        override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger {
            minBlocks += minBlock
            return allowance()
        }

        override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger {
            minBlocks += minBlock
            return permit2()
        }
    }

    /** #3341: the revoke of an allowance held inside Permit2 is followed by a read of that allowance, never of the token's own one. */
    @Test
    fun aPermit2RevokeIsRevokedOnlyByAPermit2AllowanceReadOfZero() = runBlocking {
        val permit2Send = PreparedSend(
            chain = chain, index = 0, from = owner, to = spender, valueWei = BigInteger.ZERO, nonce = 7, gasLimit = BigInteger.valueOf(69_000),
            maxFeePerGas = BigInteger.valueOf(3_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            token = usdt, kind = SendKind.PERMIT2_REVOKE,
        )
        val reads = Reads(receipt = EvmReceipt(success = true, blockNumber = 120), allowance = { error("The token's own allowance is another approval.") })
        val states = mutableListOf<RevokeState>()
        val landing = RevokeLanding(reads, permit2Send, report = { states += it }, clock = { 1_000L })

        reads.permit2 = { BigInteger.TEN }
        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.StillOpen(BigInteger.TEN)), states)

        reads.permit2 = { BigInteger.ZERO }
        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(RevokeState.Revoked(1_000L), states.last())
        assertEquals(listOf(120L, 120L), reads.minBlocks)
    }

    private fun watching(reads: Reads): Pair<RevokeLanding, MutableList<RevokeState>> {
        val states = mutableListOf<RevokeState>()
        return RevokeLanding(reads, send, report = { states += it }, clock = { 1_000L }) to states
    }

    @Test
    fun aReceiptAloneNeverSaysRevoked() = runBlocking {
        val reads = Reads(receipt = EvmReceipt(success = true, blockNumber = 120))
        val (landing, states) = watching(reads)

        assertEquals(Landing.PENDING, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.Unread), states)
        assertTrue(states.none { it is RevokeState.Revoked })
        assertEquals(listOf(120L), reads.minBlocks)
    }

    @Test
    fun anAllowanceReadOfZeroAtTheReceiptsBlockSaysRevoked() = runBlocking {
        val reads = Reads(receipt = EvmReceipt(success = true, blockNumber = 120))
        val (landing, states) = watching(reads)
        assertEquals(Landing.PENDING, landing.landing(hash))

        reads.allowance = { BigInteger.ZERO }
        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(listOf(RevokeState.Unread, RevokeState.Revoked(1_000L)), states)
        assertEquals(listOf(120L, 120L), reads.minBlocks)
        // Once the receipt has a block, a later poll reads only the allowance.
        assertEquals(1, reads.receiptReads)
    }

    @Test
    fun anAllowanceAboveZeroAfterTheReceiptSaysTheApprovalIsStillOpen() = runBlocking {
        val reads = Reads(receipt = EvmReceipt(success = true, blockNumber = 120), allowance = { BigInteger.valueOf(5) })
        val (landing, states) = watching(reads)

        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.StillOpen(BigInteger.valueOf(5))), states)
    }

    /**
     * Decision 2026-12-10: a successful receipt with no block number reads the allowance at the head. A mined receipt gains no block by being read
     * again, so waiting for one left the revoke "Not checked" until lock (lane b of the #3332 review).
     */
    @Test
    fun aReceiptWithNoBlockReadsTheAllowanceAtTheHead() = runBlocking {
        val reads = Reads(receipt = EvmReceipt(success = true, blockNumber = null), allowance = { BigInteger.ZERO })
        val (landing, states) = watching(reads)

        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.Revoked(1_000L)), states)
        assertEquals(listOf(130L), reads.minBlocks)
    }

    @Test
    fun aReceiptWithNoBlockAndAFailedHeadReadIsNotCheckedAndReadAgain() = runBlocking {
        val reads = Reads(receipt = EvmReceipt(success = true, blockNumber = null), allowance = { BigInteger.ZERO }, head = { throw IOException("down") })
        val (landing, states) = watching(reads)

        assertEquals(Landing.PENDING, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.Unread), states)
        assertTrue(reads.minBlocks.isEmpty())
        reads.head = { 131 }
        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(listOf(131L), reads.minBlocks)
    }

    @Test
    fun aFailedReceiptIsAReverted() = runBlocking {
        val (landing, states) = watching(Reads(receipt = EvmReceipt(success = false, blockNumber = 120), allowance = { BigInteger.ZERO }))

        assertEquals(Landing.REFUSED, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.Reverted), states)
    }

    @Test
    fun aRevokeWhoseNonceAnotherTransactionUsedIsDroppedOnTheSecondPoll() = runBlocking {
        val reads = Reads(confirmed = 8)
        val (landing, states) = watching(reads)

        assertEquals(Landing.PENDING, landing.landing(hash))
        assertTrue(states.isEmpty())
        assertEquals(Landing.DROPPED, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.Dropped), states)
    }

    @Test
    fun aRevokeWithNoReceiptAndAnUnusedNonceStaysPending() = runBlocking {
        val (landing, states) = watching(Reads(confirmed = 7))

        repeat(3) { assertEquals(Landing.PENDING, landing.landing(hash)) }
        assertTrue(states.isEmpty())
    }
}
