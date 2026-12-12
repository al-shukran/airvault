package app.lumio.approvals

import app.lumio.data.FakeClock
import app.lumio.data.FakeKvDao
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.provider.ProviderError
import app.lumio.evm.EvmChain
import app.lumio.tokens.Permit2
import java.math.BigInteger
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The approvals scan of #2762 T4 over a fake chain: it lists only what an allowance read shows open, and any gap leaves the network incomplete. */
class ApprovalScanTest {
    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val base = EvmChain(8453L, "Base", "ETH", 18, testnet = false, explorerUrl = null)
    private val usdc = "0x" + "a0".repeat(20)
    private val dai = "0x" + "6b".repeat(20)
    private val owner = "0x" + "1a".repeat(20)
    private val other = "0x" + "2b".repeat(20)
    private val permit2 = "0x" + "30".repeat(20)
    private val router = "0x" + "3c".repeat(20)
    private val unlimited = BigInteger.TWO.pow(256) - BigInteger.ONE

    /** A chain whose node holds blocks up to [nodeHead]: a read past it fails, as `EvmCalls` refuses a lagging endpoint (#3168). */
    private class FakeChain(var head: Long) : ApprovalReads {
        var nodeHead: Long? = null
        val events = ArrayList<ApprovalLog>()
        val allowances = HashMap<Triple<String, String, String>, BigInteger>()
        val windows = ArrayList<LongRange>()
        var failWindow: (LongRange) -> Boolean = { false }
        var maxEvents = Int.MAX_VALUE
        var allowanceFails = false
        val allowanceReads = ArrayList<Triple<String, String, String>>()

        /** The head of the node that answers allowance reads, null for [head]. It answers as of its head, so an approval after it reads 0 there. */
        var allowanceNodeHead: Long? = null
        val approvedAt = HashMap<Triple<String, String, String>, Long>()
        val allowanceMinBlocks = ArrayList<Long>()

        /** What the outside indexer holds (#2762 D1), apart from [events], and the owners it was asked for. */
        val indexerEvents = ArrayList<ApprovalLog>()
        var indexerFails = false
        var indexerHangs = false
        val indexerReads = ArrayList<String>()

        /** Permit2's events and allowances (#3341), the windows its events were read in, and the time of every block. */
        val permit2Events = ArrayList<ApprovalLog>()
        val permit2Allowances = HashMap<Triple<String, String, String>, Permit2.Allowance>()
        val permit2Windows = ArrayList<LongRange>()
        var time = 1_700_000_000L
        var timeFails = false
        val timeReads = ArrayList<Long>()
        val permit2MinBlocks = ArrayList<Long>()
        var permit2FailWindow: (LongRange) -> Boolean = { false }

        override suspend fun head(chain: EvmChain): Long = head

        override suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> {
            // A real read suspends, so the indexer's proposals run while the events are read.
            yield()
            val range = fromBlock..toBlock
            windows += range
            if (toBlock > (nodeHead ?: head)) throw ProviderError.Fatal("The endpoint is behind the asked blocks.")
            if (failWindow(range)) throw ProviderError.Transient()
            val found = events.filter { it.blockNumber in range && it.token in tokens && it.owner in owners }
            if (found.size > maxEvents) throw ProviderError.Fatal("The answer is too large to read.")
            return found
        }

        override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger {
            val key = Triple(token, owner, spender)
            allowanceReads += key
            allowanceMinBlocks += minBlock
            if (allowanceFails) throw ProviderError.Transient()
            // As EvmCalls refuses a call on an endpoint behind the asked block (#3179).
            val nodeHead = allowanceNodeHead ?: head
            if (nodeHead < minBlock) throw ProviderError.Fatal("The endpoint is behind the asked blocks.")
            if ((approvedAt[key] ?: 0L) > nodeHead) return BigInteger.ZERO
            return allowances[key] ?: BigInteger.ZERO
        }

        override suspend fun indexed(chain: EvmChain, owner: String, toBlock: Long): List<ApprovalLog> {
            indexerReads += owner
            if (indexerFails) throw ProviderError.Transient()
            if (indexerHangs) awaitCancellation()
            return indexerEvents.filter { it.owner == owner && it.blockNumber <= toBlock }
        }

        override suspend fun permit2Logs(chain: EvmChain, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> {
            yield()
            val range = fromBlock..toBlock
            permit2Windows += range
            if (toBlock > (nodeHead ?: head)) throw ProviderError.Fatal("The endpoint is behind the asked blocks.")
            if (failWindow(range) || permit2FailWindow(range)) throw ProviderError.Transient()
            return permit2Events.filter { it.blockNumber in range && it.owner in owners }
        }

        override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance {
            allowanceReads += Triple(token, owner, spender)
            permit2MinBlocks += minBlock
            if (allowanceFails) throw ProviderError.Transient()
            // As EvmCalls refuses a call on an endpoint behind the asked block (#3179).
            if ((allowanceNodeHead ?: head) < minBlock) throw ProviderError.Fatal("The endpoint is behind the asked blocks.")
            return permit2Allowances[Triple(token, owner, spender)] ?: Permit2.Allowance(BigInteger.ZERO, 0L)
        }

        override suspend fun blockTime(chain: EvmChain, height: Long): Long {
            timeReads += height
            if (timeFails) throw ProviderError.Transient()
            return time
        }
    }

    private val store = Cache(FakeKvDao(), CacheKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 }), FakeClock(1_000L))
    private val cache = ApprovalCache(store)

    private fun FakeChain.approve(block: Long, token: String, spender: String, allowance: BigInteger, by: String = owner) {
        events += ApprovalLog(token, by, spender, block)
        allowances[Triple(token, by, spender)] = allowance
        approvedAt[Triple(token, by, spender)] = block
    }

    /** [by] gave [spender] [amount] of [token] through Permit2 until [expiration], in [block] (#3341). */
    private fun FakeChain.permit(block: Long, token: String, spender: String, amount: BigInteger, expiration: Long, by: String = owner) {
        permit2Events += ApprovalLog(token, by, spender, block, permit2 = true)
        permit2Allowances[Triple(token, by, spender)] = Permit2.Allowance(amount, expiration)
    }

    private val most = BigInteger.TWO.pow(160) - BigInteger.ONE

    private fun scan(chain: FakeChain, tokens: List<String> = listOf(usdc, dai), owners: List<String> = listOf(owner)) =
        runBlocking { ApprovalScan(chain, cache).network(ethereum, tokens, owners) }

    @Test
    fun aCompleteScanListsEachApprovalWithItsCurrentAllowance() {
        val chain = FakeChain(head = 20_000_000L)
        chain.approve(12_000_000L, usdc, permit2, unlimited)
        chain.approve(19_000_000L, dai, router, BigInteger.valueOf(500))
        chain.approve(19_500_000L, dai, router, BigInteger.valueOf(500), by = other)

        assertEquals(
            ApprovalCheck.Done(
                listOf(
                    ApprovalRow(1L, usdc, owner, permit2, unlimited),
                    ApprovalRow(1L, dai, owner, router, BigInteger.valueOf(500)),
                ),
            ),
            scan(chain),
        )
        // The whole history was asked in one window, from block 0.
        assertEquals(listOf(0L..20_000_000L), chain.windows)
    }

    @Test
    fun theRowShowsTheAllowanceReadNotWhatTheEventSet() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        // Part of the allowance was spent since: the read says what is left.
        chain.allowances[Triple(usdc, owner, permit2)] = BigInteger.valueOf(7)

        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, BigInteger.valueOf(7)))), scan(chain))
    }

    @Test
    fun aRevokedApprovalIsDropped() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.approve(20L, dai, router, unlimited)
        // The unlimited USDC approval was revoked: its allowance is now 0.
        chain.allowances[Triple(usdc, owner, permit2)] = BigInteger.ZERO

        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, dai, owner, router, unlimited))), scan(chain))
        assertEquals(listOf(Triple(usdc, owner, permit2), Triple(dai, owner, router)), chain.allowanceReads)
    }

    @Test
    fun aFailedAllowanceReadLeavesTheNetworkIncomplete() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.allowanceFails = true

        assertEquals(ApprovalCheck.Incomplete, scan(chain))
    }

    /** #3179: a node behind the head could answer an allowance from before the approval, as 0, so its read fails and the network is incomplete. */
    @Test
    fun anAllowanceFromANodeBehindTheHeadLeavesTheNetworkIncomplete() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(990L, usdc, permit2, unlimited)
        chain.allowanceNodeHead = 980L

        assertEquals(ApprovalCheck.Incomplete, scan(chain))
        // The allowance is asked of a node that holds the head.
        assertEquals(listOf(1_000L), chain.allowanceMinBlocks)

        chain.allowanceNodeHead = null
        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), scan(chain))
    }

    @Test
    fun aFailedWindowIsReadAgainAtHalfItsSizeAndTheNextOneDoubles() {
        val chain = FakeChain(head = 9_999L)
        chain.approve(9_000L, usdc, permit2, unlimited)
        // The endpoint refuses a range over 3,000 blocks.
        chain.failWindow = { it.last - it.first + 1 > 3_000 }

        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), scan(chain))
        val read = chain.windows.filter { it.last - it.first + 1 <= 3_000 }
        // The read windows follow each other with no gap from block 0 to the head.
        assertEquals(0L, read.first().first)
        assertEquals(9_999L, read.last().last)
        read.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        assertEquals(listOf(0L..9_999L, 0L..4_999L, 0L..2_499L, 2_500L..7_499L, 2_500L..4_999L), chain.windows.take(5))
    }

    @Test
    fun aWindowThatFailsEvenAtOneBlockLeavesTheNetworkIncomplete() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.failWindow = { 500L in it }

        assertEquals(ApprovalCheck.Incomplete, scan(chain))
        assertTrue(chain.windows.contains(500L..500L))
        // Blocks before the failed one count as read; the failed block is read again next time.
        assertEquals(499L, runBlocking { cache.read(1L, owner) }!!.scannedTo)
        chain.failWindow = { false }
        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), scan(chain))
        assertEquals(500L..1_000L, chain.windows.last())
    }

    @Test
    fun aLaggingNodeLeavesTheNetworkIncompleteAndItsGapIsReadAgain() {
        val chain = FakeChain(head = 10_000L)
        chain.nodeHead = 9_000L
        chain.approve(9_500L, usdc, permit2, unlimited)

        assertEquals(ApprovalCheck.Incomplete, scan(chain))
        // Nothing past the node's head counts as read.
        assertEquals(9_000L, runBlocking { cache.read(1L, owner) }!!.scannedTo)

        chain.nodeHead = null
        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), scan(chain))
    }

    @Test
    fun anAnswerTooLargeToReadIsReadInSmallerWindowsAndOneBlockTooLargeIsIncomplete() {
        val chain = FakeChain(head = 1_000L)
        val spenders = (1..3).map { "0x" + "4$it".repeat(20) }
        spenders.forEachIndexed { i, spender -> chain.approve(100L + i * 300, usdc, spender, BigInteger.ONE) }
        chain.maxEvents = 1

        assertEquals(ApprovalCheck.Done(spenders.map { ApprovalRow(1L, usdc, owner, it, BigInteger.ONE) }), scan(chain))

        // Two events in one block cannot be split by a smaller window.
        val crowded = FakeChain(head = 1_000L)
        crowded.maxEvents = 1
        crowded.approve(700L, dai, permit2, BigInteger.ONE)
        crowded.approve(700L, dai, router, BigInteger.ONE)
        assertEquals(ApprovalCheck.Incomplete, runBlocking { ApprovalScan(crowded, ApprovalCache(store)).network(base, listOf(dai), listOf(owner)) })
    }

    @Test
    fun theLast64BlocksAreReadAgainNextTime() {
        val chain = FakeChain(head = 10_000L)
        assertEquals(ApprovalCheck.Done(emptyList()), scan(chain))
        assertEquals(10_000L - 64, runBlocking { cache.read(1L, owner) }!!.scannedTo)

        // A reorganisation put an approval in a block the first check had read.
        chain.approve(9_990L, usdc, permit2, unlimited)
        chain.head = 10_100L
        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), scan(chain))
        assertEquals(9_937L..10_100L, chain.windows.last())
    }

    @Test
    fun aCachedCandidateIsReadAgainWithoutItsEvent() {
        val chain = FakeChain(head = 10_000L)
        chain.approve(100L, usdc, permit2, unlimited)
        scan(chain)
        chain.events.clear()
        chain.head = 20_000L

        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), scan(chain))
        assertEquals(9_937L..20_000L, chain.windows.last())
    }

    @Test
    fun aChangedTokenSetRestartsAtBlockZero() {
        val chain = FakeChain(head = 10_000L)
        chain.approve(100L, usdc, permit2, unlimited)
        scan(chain, tokens = listOf(usdc))
        val link = "0x" + "51".repeat(20)
        chain.approve(200L, link, router, unlimited)

        assertEquals(
            ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited), ApprovalRow(1L, link, owner, router, unlimited))),
            scan(chain, tokens = listOf(usdc, link)),
        )
        assertEquals(0L..10_000L, chain.windows.last())
    }

    @Test
    fun networksAreCheckedApartAndAnIncompleteOneNeverReadsAsDone() {
        val chain = object : ApprovalReads {
            val good = FakeChain(head = 1_000L).apply { approve(10L, usdc, permit2, unlimited) }
            val bad = FakeChain(head = 1_000L).apply { failWindow = { true } }

            fun of(c: EvmChain) = if (c.chainId == 1L) good else bad
            override suspend fun head(chain: EvmChain) = of(chain).head(chain)
            override suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, fromBlock: Long, toBlock: Long) =
                of(chain).logs(chain, tokens, owners, fromBlock, toBlock)
            override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long) =
                of(chain).allowance(chain, token, owner, spender, minBlock)
            override suspend fun indexed(chain: EvmChain, owner: String, toBlock: Long) = of(chain).indexed(chain, owner, toBlock)
            override suspend fun permit2Logs(chain: EvmChain, owners: List<String>, fromBlock: Long, toBlock: Long) =
                of(chain).permit2Logs(chain, owners, fromBlock, toBlock)
            override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long) =
                of(chain).permit2Allowance(chain, token, owner, spender, minBlock)
            override suspend fun blockTime(chain: EvmChain, height: Long) = of(chain).blockTime(chain, height)
        }
        val states = runBlocking {
            ApprovalScan(chain, cache).check(listOf(ApprovalTarget(ethereum, listOf(usdc)), ApprovalTarget(base, listOf(usdc))), listOf(owner)).toList()
        }

        assertEquals(mapOf(1L to ApprovalCheck.Waiting, 8453L to ApprovalCheck.Waiting), states.first())
        assertEquals(
            mapOf(1L to ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), 8453L to ApprovalCheck.Incomplete),
            states.last(),
        )
        assertTrue(states.none { it[8453L] is ApprovalCheck.Done })
    }

    /** The states of the one network Ethereum, in the order the check sent them. */
    private fun states(chain: ApprovalReads, tokens: List<String> = listOf(usdc, dai)): List<ApprovalCheck> =
        runBlocking { ApprovalScan(chain, cache).check(listOf(ApprovalTarget(ethereum, tokens)), listOf(owner)).toList().map { it.getValue(1L) } }

    /** #2762 D1: a pair the indexer proposes is shown only once an allowance read over RPC shows it above 0, and never enters the cache. */
    @Test
    fun indexerPairsAreShownOnlyOnceAnRpcAllowanceReadShowsThemOpen() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.approve(20L, dai, router, BigInteger.ZERO)
        val link = "0x" + "51".repeat(20)
        chain.allowances[Triple(link, owner, router)] = unlimited
        chain.indexerEvents += ApprovalLog(usdc, owner, permit2, 10L)
        // Revoked: the RPC reads 0.
        chain.indexerEvents += ApprovalLog(dai, owner, router, 20L)
        // Known only to the indexer, and the RPC reads 0.
        chain.indexerEvents += ApprovalLog(dai, owner, other, 30L)
        // A token that is not checked here.
        chain.indexerEvents += ApprovalLog(link, owner, router, 40L)

        val open = ApprovalRow(1L, usdc, owner, permit2, unlimited)
        assertEquals(
            listOf(ApprovalCheck.Waiting, ApprovalCheck.Checking(), ApprovalCheck.Checking(listOf(open)), ApprovalCheck.Done(listOf(open))),
            states(chain),
        )
        assertEquals(listOf(owner), chain.indexerReads)
        // The three proposed pairs on checked tokens were read over RPC first, then the pairs of the RPC's own events.
        assertEquals(
            listOf(Triple(usdc, owner, permit2), Triple(dai, owner, router), Triple(dai, owner, other), Triple(usdc, owner, permit2), Triple(dai, owner, router)),
            chain.allowanceReads,
        )
        assertEquals(listOf(ApprovalCandidate(usdc, permit2), ApprovalCandidate(dai, router)), runBlocking { cache.read(1L, owner) }!!.candidates)
    }

    /** #2762 D1: an indexer failure leaves the check as the RPC scan makes it, with no other state. */
    @Test
    fun anIndexerFailureFallsBackToTheRpcScan() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.indexerFails = true

        val open = ApprovalRow(1L, usdc, owner, permit2, unlimited)
        assertEquals(listOf(ApprovalCheck.Waiting, ApprovalCheck.Checking(), ApprovalCheck.Done(listOf(open))), states(chain))
        assertEquals(listOf(owner), chain.indexerReads)
    }

    /** #2762 D1: rows the indexer's pairs showed never make a network complete; the RPC event read still decides. */
    @Test
    fun indexerRowsNeverMakeANetworkComplete() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.indexerEvents += ApprovalLog(usdc, owner, permit2, 10L)
        chain.failWindow = { true }

        val states = states(chain)
        assertEquals(ApprovalCheck.Checking(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), states[2])
        assertEquals(ApprovalCheck.Incomplete, states.last())
    }

    /** #2762 D1: an indexer read still running when the RPC read ends is cancelled; it never holds the check back. */
    @Test
    fun aSlowIndexerNeverHoldsTheCheckBack() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.indexerHangs = true

        val states = runBlocking { withTimeout(5_000L) { ApprovalScan(chain, cache).check(listOf(ApprovalTarget(ethereum, listOf(usdc, dai))), listOf(owner)).toList() } }
        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited))), states.last().getValue(1L))
        assertEquals(listOf(owner), chain.indexerReads)
    }
    /** #3341: an allowance held inside Permit2 is a row of its own, beside the token's own approval of Permit2, read over the same blocks. */
    @Test
    fun aPermit2AllowanceIsListedBesideTheTokensOwnApproval() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, usdc, permit2, unlimited)
        chain.permit(20L, usdc, router, most, expiration = chain.time + 3_600)

        assertEquals(
            ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, permit2, unlimited), ApprovalRow(1L, usdc, owner, router, most, permit2 = true))),
            scan(chain),
        )
        assertEquals(listOf(0L..1_000L), chain.permit2Windows)
        // The time is read once, at the head the allowances were read at.
        assertEquals(listOf(1_000L), chain.timeReads)
        // Each Permit2 allowance is asked of an endpoint that holds the head: one behind it could read a revoked allowance as open (#3179).
        assertEquals(listOf(1_000L), chain.permit2MinBlocks)
    }

    /** #3341: Permit2 lets no one move an allowance past its expiration, so an expired one is not listed; one that expires at the head's time still is. */
    @Test
    fun anExpiredOrSpentPermit2AllowanceIsNotListed() {
        val chain = FakeChain(head = 1_000L)
        chain.permit(20L, usdc, router, most, expiration = chain.time - 1)
        chain.permit(30L, dai, router, BigInteger.ZERO, expiration = chain.time + 3_600)
        chain.permit(40L, dai, other, BigInteger.ONE, expiration = chain.time)

        assertEquals(ApprovalCheck.Done(listOf(ApprovalRow(1L, dai, owner, other, BigInteger.ONE, permit2 = true))), scan(chain))
    }

    /** #3341: as for ERC-20 approvals, only the checked tokens are listed; Permit2's events of other tokens are not read further. */
    @Test
    fun aPermit2AllowanceOfATokenThatIsNotCheckedIsLeftOut() {
        val chain = FakeChain(head = 1_000L)
        chain.permit(20L, "0x" + "51".repeat(20), router, most, expiration = chain.time + 3_600)

        assertEquals(ApprovalCheck.Done(emptyList()), scan(chain))
        assertTrue(chain.allowanceReads.isEmpty())
        assertTrue(chain.timeReads.isEmpty())
    }

    /** #3341: a Permit2 event read, a Permit2 allowance read or the time read that fails leaves the network incomplete, never with fewer rows. */
    @Test
    fun aFailedPermit2ReadLeavesTheNetworkIncomplete() {
        val chain = FakeChain(head = 1_000L)
        chain.approve(10L, dai, router, unlimited)
        chain.permit(20L, usdc, router, most, expiration = chain.time + 3_600)

        chain.permit2FailWindow = { 500L in it }
        assertEquals(ApprovalCheck.Incomplete, scan(chain))
        // The ERC-20 events were read to the head, but the blocks count as read only as far as both reads went.
        assertEquals(499L, runBlocking { cache.read(1L, owner) }!!.scannedTo)
        chain.permit2FailWindow = { false }

        chain.timeFails = true
        assertEquals(ApprovalCheck.Incomplete, scan(chain))
        chain.timeFails = false

        chain.allowanceFails = true
        assertEquals(ApprovalCheck.Incomplete, scan(chain))
        chain.allowanceFails = false

        assertEquals(
            ApprovalCheck.Done(listOf(ApprovalRow(1L, dai, owner, router, unlimited), ApprovalRow(1L, usdc, owner, router, most, permit2 = true))),
            scan(chain),
        )
    }

    /** #3341: a Permit2 candidate is kept in the cache apart from the token's own approval of the same spender, and read again without its event. */
    @Test
    fun aCachedPermit2CandidateIsReadAgainWithoutItsEvent() {
        val chain = FakeChain(head = 10_000L)
        chain.approve(100L, usdc, router, unlimited)
        chain.permit(200L, usdc, router, most, expiration = chain.time + 3_600)
        scan(chain)
        assertEquals(listOf(ApprovalCandidate(usdc, router), ApprovalCandidate(usdc, router, permit2 = true)), runBlocking { cache.read(1L, owner) }!!.candidates)
        chain.events.clear()
        chain.permit2Events.clear()
        chain.head = 20_000L

        assertEquals(
            ApprovalCheck.Done(listOf(ApprovalRow(1L, usdc, owner, router, unlimited), ApprovalRow(1L, usdc, owner, router, most, permit2 = true))),
            scan(chain),
        )
        assertEquals(9_937L..20_000L, chain.permit2Windows.last())
    }

    @Test
    fun aHeadAtTheLargestBlockNumberEndsTheCheckAsIncompleteBeforeAnyEventReadWhenEveryWindowIsRefused() {
        val chain = FakeChain(head = Long.MAX_VALUE)
        chain.failWindow = { true }

        assertEquals(ApprovalCheck.Incomplete, runBlocking { withTimeoutOrNull(3_000) { ApprovalScan(chain, cache).network(ethereum, listOf(usdc, dai), listOf(owner)) } })
        assertTrue(chain.windows.isEmpty())
        assertTrue(chain.indexerReads.isEmpty())
    }

    @Test
    fun aHeadAtTheLargestBlockNumberEndsTheCheckAsIncompleteBeforeAnyEventReadWhenEveryWindowIsAnswered() {
        val chain = FakeChain(head = Long.MAX_VALUE)

        assertEquals(ApprovalCheck.Incomplete, runBlocking { withTimeoutOrNull(3_000) { ApprovalScan(chain, cache).network(ethereum, listOf(usdc, dai), listOf(owner)) } })
        assertTrue(chain.windows.isEmpty())
        assertTrue(chain.indexerReads.isEmpty())
    }

    /** A head of 2^40 whose endpoint refuses every event window longer than one block and answers each one-block window with no event (#3735). */
    private class OneBlockEndpoint(val clock: FakeClock = FakeClock(), private val stepMs: Long = 0L) : ApprovalReads {
        var reads = 0
        override suspend fun head(chain: EvmChain): Long = 1L shl 40

        override suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> = oneBlock(fromBlock, toBlock)

        override suspend fun permit2Logs(chain: EvmChain, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> = oneBlock(fromBlock, toBlock)

        private suspend fun oneBlock(fromBlock: Long, toBlock: Long): List<ApprovalLog> {
            // A real read suspends, so the timeout of the test can end a scan that reads on.
            yield()
            reads++
            clock.now += stepMs
            if (fromBlock != toBlock) throw ProviderError.Transient()
            return emptyList()
        }

        override suspend fun indexed(chain: EvmChain, owner: String, toBlock: Long): List<ApprovalLog> = emptyList()

        // No row is read: the events name no candidate and the indexer proposes none.
        override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger = TODO()

        override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance = TODO()

        override suspend fun blockTime(chain: EvmChain, height: Long): Long = TODO()
    }

    // The scan tries up to MAX_WINDOWS windows, about 5 s on a developer machine.
    // The guard only stops a hang, so it sits far above that: a 10 s guard failed
    // on a loaded CI runner (run 48980731283).
    @Test
    fun aHugeHeadAnsweredOneBlockAtATimeEndsTheCheckAsIncompleteAtTheWindowCap() {
        assertEquals(ApprovalCheck.Incomplete, runBlocking { withTimeoutOrNull(60_000) { ApprovalScan(OneBlockEndpoint(), cache).network(ethereum, listOf(usdc, dai), listOf(owner)) } })
    }

    @Test
    fun aScanPastTenMinutesEndsTheCheckAsIncompleteBeforeTheWindowCap() {
        // Each read takes a second of the scan's clock, so ten minutes end the scan after about 600 reads (#3735).
        val endpoint = OneBlockEndpoint(stepMs = 1_000L)

        assertEquals(ApprovalCheck.Incomplete, runBlocking { withTimeoutOrNull(10_000) { ApprovalScan(endpoint, cache, endpoint.clock).network(ethereum, listOf(usdc, dai), listOf(owner)) } })
        assertTrue(endpoint.reads < 2_000)
    }
}
