package app.lumio.approvals

import app.lumio.data.provider.EvmReceipt
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendKind
import app.lumio.send.Landing
import app.lumio.tokens.Permit2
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
        var permit2: () -> Permit2.Allowance = { error("Only a Permit2 revoke reads Permit2.") },
        var time: Long = NOW,
    ) : RevokeReads {
        val minBlocks = mutableListOf<Long>()
        val timeReads = mutableListOf<Long>()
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

        override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance {
            minBlocks += minBlock
            return permit2()
        }

        override suspend fun blockTime(chain: EvmChain, height: Long): Long {
            timeReads += height
            return time
        }
    }

    private companion object {
        const val NOW = 1_700_000_000L
    }

    /**
     * #3341: Permit2 lets no one move an allowance past its expiration, so the review and the watch read one that expired before the block they read
     * at as 0, as the approvals scan leaves it off the list: the review is Nothing to Revoke and builds nothing. One that expires at that block's time
     * still reads its amount, an amount of 0 needs no time read, and a token's own allowance never reads Permit2.
     */
    @Test
    fun anExpiredPermit2AllowanceReadsZeroInTheReviewAndTheWatch() = runBlocking {
        val reads = Reads(allowance = { BigInteger.TEN })
        suspend fun open(permit2: Boolean) = reads.openAllowance(chain, usdt.contract, owner, spender, permit2, at = 130)

        reads.permit2 = { Permit2.Allowance(BigInteger.TEN, NOW - 1) }
        assertEquals(BigInteger.ZERO, open(permit2 = true))
        var built = 0
        assertEquals(RevokeReview.Zero, reviewOf({ open(permit2 = true) }) { built++; error("Nothing is built.") })
        assertEquals(0, built)
        assertEquals(listOf(130L, 130L), reads.timeReads)

        reads.permit2 = { Permit2.Allowance(BigInteger.TEN, NOW) }
        assertEquals(BigInteger.TEN, open(permit2 = true))
        reads.timeReads.clear()
        reads.permit2 = { Permit2.Allowance(BigInteger.ZERO, NOW + 3_600) }
        assertEquals(BigInteger.ZERO, open(permit2 = true))
        assertTrue(reads.timeReads.isEmpty())
        reads.permit2 = { error("The token's own allowance is another approval.") }
        assertEquals(BigInteger.TEN, open(permit2 = false))

        // The watch after a Permit2 revoke reads the time of the receipt's block.
        val permit2Send = PreparedSend(
            chain = chain, index = 0, from = owner, to = spender, valueWei = BigInteger.ZERO, nonce = 7, gasLimit = BigInteger.valueOf(69_000),
            maxFeePerGas = BigInteger.valueOf(3_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            token = usdt, kind = SendKind.PERMIT2_REVOKE,
        )
        reads.receipt = EvmReceipt(success = true, blockNumber = 120)
        reads.permit2 = { Permit2.Allowance(BigInteger.TEN, NOW - 1) }
        val states = mutableListOf<RevokeState>()
        assertEquals(Landing.LANDED, RevokeLanding(reads, permit2Send, report = { states += it }, clock = { 1_000L }).landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.Revoked(1_000L)), states)
        assertEquals(listOf(120L), reads.timeReads)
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

        reads.permit2 = { Permit2.Allowance(BigInteger.TEN, NOW + 3_600) }
        assertEquals(Landing.LANDED, landing.landing(hash))
        assertEquals(listOf<RevokeState>(RevokeState.StillOpen(BigInteger.TEN)), states)

        reads.permit2 = { Permit2.Allowance(BigInteger.ZERO, NOW + 3_600) }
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
