package app.lumio.approvals

import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmRevoke
import app.lumio.evm.PreparedSend
import app.lumio.evm.RpcFailure
import app.lumio.evm.SendKind
import app.lumio.tokens.Token
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import app.lumio.ui.send.namedWithAddress
import org.junit.Test

/**
 * The review of a revoke (#2762 T6, Decision 2026-12-10): an allowance that reads 0 is Nothing to Revoke, a failed read builds nothing, a refused
 * estimate is refused, and an account that holds less than the revoke can cost gets no Show to Lensly. The list rows follow each revoke, and a row
 * leaves only once its allowance read 0 after its network's check started.
 */
class RevokeReviewTest {
    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val usdt = Token(1L, "0xdac17f958d2ee523a2206206994597c13d831ec7", "USDT", "Tether USD", 6)

    private fun revoke(balance: BigInteger) = PreparedSend(
        chain = chain, index = 0, from = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94", to = "0x1111111111111111111111111111111111111111",
        valueWei = BigInteger.ZERO, nonce = 7, gasLimit = BigInteger.valueOf(69_000), maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L), balanceWei = balance, token = usdt, kind = SendKind.REVOKE,
    )

    private val fee = BigInteger.valueOf(69_000L * 3_000_000_000L)
    private val unlimited = BigInteger.TWO.pow(256) - BigInteger.ONE

    @Test
    fun anAllowanceOfZeroIsNothingToRevokeAndBuildsNothing() = runBlocking {
        var built = 0
        assertEquals(RevokeReview.Zero, reviewOf({ BigInteger.ZERO }) { built++; revoke(fee) })
        assertEquals(0, built)
    }

    @Test
    fun aFailedReadBuildsNothing() = runBlocking {
        assertEquals(RevokeReview.ReadFailed(null), reviewOf({ throw IOException("down") }) { revoke(fee) })
        assertEquals(RevokeReview.ReadFailed(unlimited), reviewOf({ unlimited }) { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.") })
    }

    @Test
    fun aRefusedEstimateIsRefusedWithItsReason() = runBlocking {
        assertEquals(RevokeReview.NoEstimate(null, unlimited), reviewOf({ unlimited }) { throw EvmRevoke.NoEstimate(null) })
        val tooHigh = reviewOf({ unlimited }) { throw EvmRevoke.NoEstimate(EvmRevoke.ESTIMATE_TOO_HIGH) }
        assertEquals(EvmRevoke.ESTIMATE_TOO_HIGH, (tooHigh as RevokeReview.NoEstimate).words)
    }

    @Test
    fun anAccountThatCannotPayTheMaxFeeGetsNoShowToLensly() {
        runBlocking {
            assertIs<RevokeReview.NoFunds>(reviewOf({ unlimited }) { revoke(fee - BigInteger.ONE) })
            assertIs<RevokeReview.Ready>(reviewOf({ unlimited }) { revoke(fee) })
        }
    }

    @Test
    fun eachRevokeStateMarksItsRowAndOnlyAReadOfZeroTakesItOff() {
        assertEquals(RevokeMark.CONFIRMING, RevokeState.Pending.mark())
        assertEquals("Revoke failed", RevokeState.Reverted.mark()?.words)
        assertEquals("Revoke failed", RevokeState.Dropped.mark()?.words)
        assertEquals("Revoke failed", RevokeState.NotTaken.mark()?.words)
        assertEquals("Not checked", RevokeState.Unread.mark()?.words)
        assertEquals("Revoke not confirmed", RevokeState.Unknown.mark()?.words)
        assertEquals("Still open", RevokeState.StillOpen(BigInteger.ONE).mark()?.words)
        assertNull(RevokeState.Revoked(1L).mark())
    }

    @Test
    fun aRevokedRowLeavesOnlyAChecksThatStartedBeforeItsReadOfZero() {
        val row = ApprovalRow(1L, usdt.contract, "0x9858effd232b4033e47d90003d41ec34ecaeda94", "0x1111111111111111111111111111111111111111", unlimited)
        val checks = mapOf(1L to ApprovalCheck.Done(listOf(row)))
        val revoked = mapOf(row.key() to RevokeState.Revoked(atMs = 500L))

        assertEquals(emptyList(), (withoutRevoked(checks, revoked, mapOf(1L to 100L)).getValue(1L) as ApprovalCheck.Done).rows)
        // No check started on this page for the row's network: the read of 0 is the newest word on it, so the row leaves.
        assertEquals(emptyList(), (withoutRevoked(checks, revoked, emptyMap()).getValue(1L) as ApprovalCheck.Done).rows)
        // A check that started after the read of 0 and still finds the row read it above 0 again: the row stays.
        assertEquals(listOf(row), (withoutRevoked(checks, revoked, mapOf(1L to 900L)).getValue(1L) as ApprovalCheck.Done).rows)
        assertEquals(listOf(row), (withoutRevoked(checks, mapOf(row.key() to RevokeState.Unread), mapOf(1L to 100L)).getValue(1L) as ApprovalCheck.Done).rows)
    }

    @Test
    fun theWordsThatAreNotAboutAReadOfZeroSayTheSpenderMayStillMoveTheToken() {
        val copy = RevokeCopy(
            symbol = "USDT", tokenName = "Tether USD", decimals = 6, network = "Ethereum", chainId = 1L, coin = "ETH", coinDecimals = 18,
            spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = "0x9c2B7a41E0d83F5a61c7D4b0e2A9F13c58E6d70B",
            account = "PulsarNova", index = 5, walletName = "Air 1", owner = "0x10203040506070809000a0b0c0d0e0f08191122B",
        )
        val stillMove = "Unknown Spender 0x9c2B 7a41 E0d8 3F5a 61c7 D4b0 e2A9 F13c 58E6 d70B may still be able to move your USDT."
        assertEquals("The revoke did not run, so it changed nothing. $stillMove", copy.revertedBody)
        assertEquals("Another transaction used its nonce, so this revoke can no longer confirm. $stillMove", copy.droppedBody)
        assertEquals(
            "A confirmed transaction from ${namedWithAddress("PulsarNova", copy.owner)} used nonce 41. This revoke was dropped, and you paid no fee for it.",
            copy.droppedHappened(41L),
        )
        assertEquals("The network did not take this revoke, so it changed nothing. $stillMove", copy.notTakenBody)
        assertEquals("Your revoke may have reached the network. Until it confirms, $stillMove", copy.unknownBody)
        assertEquals("Revoke This USDT Approval?", copy.heading)
        assertEquals("PulsarNova #5", copy.fromTitle)
        assertEquals("Unlimited", copy.allowanceValue(unlimited))
        assertEquals("1,000.5 USDT", copy.allowanceValue(BigInteger.valueOf(1_000_500_000L)))
    }

    /**
     * #3407: Lensly reads a Permit2 revoke from the version after 1.3.0 on, and Lumio pairs with 1.3.0, which shows it as an unknown call. So the line
     * above Show to Lensly says what each does, and never that every Lensly shows the spender and the 0. A mismatched reply asks for the call to
     * Permit2, which every Lensly version shows for it (#3341), and Nothing to Revoke says what Permit2 lets the spender move, which an expired
     * allowance also leaves at none.
     */
    @Test
    fun aPermit2RevokeSaysWhatLensly130AndLaterVersionsShow() {
        val copy = RevokeCopy(
            symbol = "USDT", tokenName = "Tether USD", decimals = 6, network = "Ethereum", chainId = 1L, coin = "ETH", coinDecimals = 18,
            spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = "0x9c2B7a41E0d83F5a61c7D4b0e2A9F13c58E6d70B",
            account = "PulsarNova", index = 5, walletName = "Air 1", owner = "0x10203040506070809000a0b0c0d0e0f08191122B", permit2 = true,
        )
        assertEquals(
            "Lensly 1.3.0 cannot read this call to Permit2. It warns before it signs it, or refuses it when Unknown Contract Calls is set to Refuse. Later versions show this spender, token and new allowance of 0 next.",
            copy.next,
        )
        assertEquals(
            "On Lensly, check that it shows a call to Permit2 0x0000 0000 0022 D473 030F 116d DEE9 F6B4 3aC7 8BA3, then scan its reply again.",
            copy.mismatchNext,
        )
        assertEquals(
            "Unknown Spender 0x9c2B 7a41 E0d8 3F5a 61c7 D4b0 e2A9 F13c 58E6 d70B can move none of your USDT through Permit2 on Ethereum now. There is no fee to pay.",
            copy.zeroBody,
        )
    }

    /**
     * #3386: a revoke of an account whose Display Name looks like part of an address, or for a spender whose name Lumio holds does, says why on the
     * From row and the spender card, above the line each had. Otherwise both lines are as they were.
     */
    @Test
    fun theReviewSaysWhyANameIsNotShown() {
        fun copy(addressLike: Boolean) = RevokeCopy(
            symbol = "USDT", tokenName = "Tether USD", decimals = 6, network = "Ethereum", chainId = 1L, coin = "ETH", coinDecimals = 18,
            spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = "0x9c2B7a41E0d83F5a61c7D4b0e2A9F13c58E6d70B",
            account = "Air 1 5", index = 5, walletName = "Air 1", owner = "0x10203040506070809000a0b0c0d0e0f08191122B",
            accountAddressLike = addressLike, spenderAddressLike = addressLike,
        )
        val from = copy(false).fromDetail
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n$from", copy(true).fromDetail)
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n${SpenderSource.UNKNOWN.detail}", copy(true).spenderDetail)
        assertEquals(SpenderSource.UNKNOWN.detail, copy(false).spenderDetail)
        assertEquals(false, from.contains(ADDRESS_LIKE_NAME_REASON))
    }
}
