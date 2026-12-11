package app.lumio

import app.airvault.core.model.AddressGroups
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.isolated
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxStore
import app.lumio.evm.EvmChain
import app.lumio.send.cancel.EvmFee
import app.lumio.transactions.evmNetwork
import app.lumio.ui.kit.canonicalAddress
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The pending sends the EVM fee sheet lists as nonces in use (#2988): which attempts stand for a nonce in use, and the line each row shows, as the approved
 * frame us-sheet-eth writes it.
 */
class EvmNoncesInUseTest {
    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val base = EvmChain(8453L, "Base", "ETH", 18, false, "https://basescan.org")
    private val bob = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    private val bobNotes = AddressNotes(null, AddressBookEntry("bob", bob, "Bob", null))

    /** 2026-12-07 14:02 UTC. */
    private val at1402 = 1_796_652_120_000L

    private fun attempt(nonce: Long, sentAtMs: Long = at1402, chain: EvmChain = ethereum, txid: String = "0x$nonce$sentAtMs") = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = txid,
        plannedFee = BigInteger.ONE,
        sentAtMs = sentAtMs,
        status = AttemptStatus.PENDING,
        chain = TxStore.networkKey(evmNetwork(chain)),
        slot = AttemptSlot.Evm(nonce),
    )

    /**
     * With confirmed count 5 and pending count 7, nonces 5 and 6 are in use: nonce 4 is in a block, 7 is the next one, an attempt on another chain holds
     * another account nonce (sent later, so it would stand for nonce 6 if the chain were not checked), and a Solana attempt holds none. Of two attempts at nonce 5 the one sent last stands for it. Highest nonce first.
     */
    @Test
    fun onlyTheNoncesFromTheConfirmedCountToBelowThePendingCountOnThisChainAreListedOneAttemptEachHighestFirst() {
        val first = attempt(5, sentAtMs = at1402)
        val replacement = attempt(5, sentAtMs = at1402 + 60_000)
        val six = attempt(6)
        val attempts = listOf(
            attempt(4), first, six, replacement, attempt(7), attempt(6, sentAtMs = at1402 + 120_000, chain = base, txid = "0xbase"),
            attempt(6).copy(slot = AttemptSlot.Solana("ab"), txid = "sol"),
        )

        val listed = pendingNonceAttempts(attempts, evmNetwork(ethereum), confirmed = 5, pending = 7)

        assertEquals(listOf(6L to six, 5L to replacement), listed)
    }

    /**
     * #3220 (Decision 2026-12-10): a send in a nonce in use must pay the replacement minimum over every pending attempt at that nonce. At nonce 5 a send
     * at 2.4 gwei (priority fee 1 gwei) and its replacement at 3 gwei (1.5 gwei) set 3.3 and 1.65 gwei. Nonce 6 holds an attempt with no fee, so it has
     * no known minimum; nonce 4 is in a block, and an attempt on another chain counts for none.
     */
    @Test
    fun theReplacementMinimumOfANonceInUseIsTakenOverEveryPendingAttemptAtIt() {
        val attempts = listOf(
            paid(5, 2_400_000_000L, 1_000_000_000L), paid(5, 3_000_000_000L, 1_500_000_000L), attempt(6),
            paid(4, 9_000_000_000L, 9_000_000_000L), paid(5, 9_000_000_000L, 9_000_000_000L, chain = base),
        )

        val minimums = replacementMinimums(attempts, evmNetwork(ethereum), confirmed = 5)

        assertEquals(mapOf(5L to EvmFee(BigInteger.valueOf(3_300_000_000L), BigInteger.valueOf(1_650_000_000L))), minimums)
    }

    /**
     * A pending attempt Lumio stored at a queued nonce, above the pending count (sent in a gap), gets its replacement minimum too (Decision 2026-12-10):
     * with confirmed count 5 and pending count 6, an attempt at nonce 9 at 300 gwei (priority fee 2 gwei) sets 330 and 2.2 gwei; nonce 4 is in a block.
     */
    @Test
    fun aStoredPendingAttemptAtAQueuedNonceAboveThePendingCountGetsItsReplacementMinimum() {
        val minimums = replacementMinimums(listOf(paid(9, 300_000_000_000L, 2_000_000_000L), paid(4, 9_000_000_000L, 9_000_000_000L)), evmNetwork(ethereum), confirmed = 5)

        assertEquals(mapOf(9L to EvmFee(BigInteger.valueOf(330_000_000_000L), BigInteger.valueOf(2_200_000_000L))), minimums)
    }

    private fun paid(nonce: Long, cap: Long, tip: Long, chain: EvmChain = ethereum) = attempt(nonce, chain = chain, txid = "0x$nonce$cap$chain").copy(
        maxFeePerGas = BigInteger.valueOf(cap),
        feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(tip), BigInteger.valueOf(21_000), legacy = false),
    )

    /** Nothing is in use when the confirmed and the pending counts are the same. */
    @Test
    fun withNothingPendingNoNonceIsListed() {
        assertEquals(emptyList<Pair<Long, SendAttempt>>(), pendingNonceAttempts(listOf(attempt(4), attempt(5)), evmNetwork(ethereum), confirmed = 5, pending = 5))
    }

    /** The frame's line: amount, recipient by name, the time sent and the fee cap in gwei. */
    @Test
    fun theLineNamesTheAmountTheRecipientTheTimeAndTheFeeCap() {
        val usdc = TxAsset(contract = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", symbol = "USDC", name = "USD Coin", decimals = 6)
        val sent = attempt(41).copy(amount = BigInteger.valueOf(1_000_000_000L), asset = usdc, recipient = bob, maxFeePerGas = BigInteger.valueOf(2_400_000_000L))

        assertEquals("1,000 USDC to ${isolated("Bob")} · sent 14:02 · max fee 2.4 gwei", evmPendingNonceLine(sent, bobNotes, ZoneOffset.UTC))
        assertEquals(
            "1,000 USDC to ${AddressGroups.compact(canonicalAddress(bob))} · sent 14:02 · max fee 2.4 gwei",
            evmPendingNonceLine(sent, null, ZoneOffset.UTC),
        )
    }

    /** The whole part of the amount is in groups of three, and every decimal stays. */
    @Test
    fun theAmountKeepsEveryDecimalWithItsWholePartGrouped() {
        val eth = TxAsset(contract = null, symbol = "ETH", name = "Ethereum", decimals = 18)
        val sent = attempt(41).copy(amount = BigInteger("1234567000000000000000001"), asset = eth)

        assertEquals("1,234,567.000000000000000001 ETH · sent 14:02", evmPendingNonceLine(sent, null, ZoneOffset.UTC))
    }

    /** An attempt stored before the amount, the recipient and the fee cap were kept shows the time it was sent alone. */
    @Test
    fun anAttemptWithoutItsAmountRecipientAndFeeShowsTheTimeAlone() {
        assertEquals("sent 14:02", evmPendingNonceLine(attempt(41), bobNotes, ZoneOffset.UTC))
    }
}
