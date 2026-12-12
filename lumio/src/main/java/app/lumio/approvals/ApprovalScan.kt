package app.lumio.approvals

import app.lumio.data.Clock
import app.lumio.data.MonotonicClock
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.tx.TxStore
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.tokens.Erc20
import app.lumio.tokens.Permit2
import java.math.BigInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The chain reads the approvals scan makes. Any failure throws. */
interface ApprovalReads {
    /** The newest block number on [chain]. */
    suspend fun head(chain: EvmChain): Long

    /** The Approval events of [owners] on [tokens] from [fromBlock] to [toBlock], both included, from an endpoint that holds every one of those blocks. */
    suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog>

    /** What [spender] may still take of [owner]'s [token] now, from an endpoint that holds block [minBlock]: one behind it answers from older state (#3179). */
    suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger

    /** The Approval events of [owner] up to [toBlock] as an outside indexer holds them (#2762 D1): proposals only, never a result. */
    suspend fun indexed(chain: EvmChain, owner: String, toBlock: Long): List<ApprovalLog>

    /** The Permit2 Approval and Permit events of [owners] on any token from [fromBlock] to [toBlock], both included, from an endpoint that holds every one of those blocks (#3341). */
    suspend fun permit2Logs(chain: EvmChain, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog>

    /** What [spender] may still move of [owner]'s [token] through Permit2 now, and until when, from an endpoint that holds block [minBlock] (#3341). */
    suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance

    /** The time of block [height], in seconds. */
    suspend fun blockTime(chain: EvmChain, height: Long): Long
}

/** [ApprovalReads] through the app's EVM reads, at the priority of a screen the owner is looking at. */
class EvmApprovalReads(private val reads: EvmReads) : ApprovalReads {
    override suspend fun head(chain: EvmChain): Long = reads.head(chain)

    override suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> =
        reads.approvalLogs(chain, tokens, owners, fromBlock, toBlock)

    override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger =
        Erc20.allowanceOf(reads.heldCall(chain, token, Erc20.allowance(owner, spender), minBlock))

    override suspend fun indexed(chain: EvmChain, owner: String, toBlock: Long): List<ApprovalLog> = reads.indexedApprovalLogs(chain, owner, toBlock)

    override suspend fun permit2Logs(chain: EvmChain, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> =
        reads.permit2Logs(chain, owners, fromBlock, toBlock)

    override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance =
        Permit2.allowanceOf(reads.heldCall(chain, Permit2.ADDRESS, Permit2.allowance(owner, token, spender), minBlock))

    override suspend fun blockTime(chain: EvmChain, height: Long): Long = reads.blockTime(chain, height)
}

/**
 * One open approval: [spender] may take up to [allowance] of [owner]'s [token] on [chainId], as an allowance read answered it. Addresses in lower case.
 * A [permit2] row is an allowance held inside Permit2 that has not expired (#3341), any other one the token contract's own ERC-20 allowance.
 */
data class ApprovalRow(val chainId: Long, val token: String, val owner: String, val spender: String, val allowance: BigInteger, val permit2: Boolean = false)

/** Where the check of one network stands. */
sealed interface ApprovalCheck {
    /** Not started yet. */
    data object Waiting : ApprovalCheck

    /**
     * Reading. [found] are open approvals already shown open by an allowance read, from the pairs an indexer proposed (#2762 D1). The network can hold
     * more, so they never stand for all of its approvals.
     */
    data class Checking(val found: List<ApprovalRow> = emptyList()) : ApprovalCheck

    /** Every block and every allowance was read: [rows] are all the open approvals of the checked tokens, and none when it is empty. */
    data class Done(val rows: List<ApprovalRow>) : ApprovalCheck

    /** A read failed or could not be trusted, so the network was not fully checked. It never stands for "no approvals". */
    data object Incomplete : ApprovalCheck
}

/** One network to check: its [chain] and the token contracts [tokens] read there ([ApprovalTokens.onChain]). */
class ApprovalTarget(val chain: EvmChain, val tokens: List<String>)

/**
 * The approvals check of #2762. On each network it reads the Approval events of the owners from the first block it has not read to the head, in
 * windows: the first window is the whole range, a failed window is read again at half its size, a read window doubles the next one, and a failed
 * one-block window, or a scan that reads [MAX_WINDOWS] windows or runs past [SCAN_MS] (#3735), ends the network as [ApprovalCheck.Incomplete]. Each token and spender an event
 * named, and each one the cache named, gets an allowance read from an endpoint that holds the head; an allowance above 0 is a row. Any failure leaves the network
 * incomplete, never with fewer rows.
 *
 * Meanwhile an outside indexer is asked for each owner's Approval events (#2762 D1). It only proposes: a pair it names on a checked token is shown as
 * found while the network is still read, and only once an allowance read over RPC shows it above 0. Its pairs never enter the cache, the result or the
 * decision that a network is complete. A failed indexer read, or one still running when the event read ends, leaves the check as it is without it.
 *
 * Permit2 allowances (#3341) are read the same way, over the same blocks: Permit2's Approval and Permit events of the owners on the checked tokens
 * name the candidates, and a Permit2 allowance read decides. A Permit2 allowance above 0 is a row unless it expired before the head block's time, as
 * Permit2 then lets no one move it; a failed read of that time leaves the network incomplete.
 */
class ApprovalScan(private val reads: ApprovalReads, private val cache: ApprovalCache, private val clock: Clock = MonotonicClock) {
    private companion object {
        /** The windows one event read may try, refused or answered: enough for any real chain history, while a huge head cannot hold the check (#3735). */
        const val MAX_WINDOWS = 1_000_000

        /** The time one network scan may run from its head read. Past it the scan ends as incomplete, so a slow endpoint cannot hold the check for hours (#3735). */
        const val SCAN_MS = 10 * 60 * 1_000L
    }

    /** The state of every network of [targets], sent again each time one changes. Networks are checked at the same time. */
    fun check(targets: List<ApprovalTarget>, owners: List<String>): Flow<Map<Long, ApprovalCheck>> = channelFlow {
        val states = LinkedHashMap<Long, ApprovalCheck>()
        targets.forEach { states[it.chain.chainId] = ApprovalCheck.Waiting }
        val lock = Mutex()
        suspend fun set(chainId: Long, state: ApprovalCheck) = lock.withLock {
            states[chainId] = state
            send(states.toMap())
        }
        send(states.toMap())
        for (target in targets) {
            launch {
                set(target.chain.chainId, ApprovalCheck.Checking())
                set(target.chain.chainId, network(target.chain, target.tokens, owners) { found -> set(target.chain.chainId, ApprovalCheck.Checking(found)) })
            }
        }
    }

    /** The check of one network: [ApprovalCheck.Done] or [ApprovalCheck.Incomplete]. [found] gets the rows the indexer's pairs showed open, if any. */
    suspend fun network(chain: EvmChain, tokens: List<String>, owners: List<String>, found: suspend (List<ApprovalRow>) -> Unit = {}): ApprovalCheck = try {
        val sortedTokens = tokens.map { it.lowercase() }.distinct().sorted()
        val distinctOwners = owners.map { it.lowercase() }.distinct()
        if (sortedTokens.isEmpty() || distinctOwners.isEmpty()) {
            ApprovalCheck.Done(emptyList())
        } else {
            val deadline = clock.nowMs() + SCAN_MS
            coroutineScope {
                val head = reads.head(chain)
                // [logs] adds one to a head of Long.MAX_VALUE and overflows (#3725): such a check ends as incomplete before any event read.
                if (head == Long.MAX_VALUE) return@coroutineScope ApprovalCheck.Incomplete
                val proposals = launch { propose(chain, sortedTokens, distinctOwners, head, found) }
                checked(chain, sortedTokens, distinctOwners, head, deadline).also { proposals.cancel() }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ApprovalCheck.Incomplete
    }

    /**
     * The indexer's pairs of [owners] on [tokens] that an allowance read at [head] shows open, given to [found]. A pair on another token is left out, as
     * the event read covers only [tokens]. Any failure gives no row for that owner or pair; it never fails the network.
     */
    private suspend fun propose(chain: EvmChain, tokens: List<String>, owners: List<String>, head: Long, found: suspend (List<ApprovalRow>) -> Unit) {
        val checked = tokens.toSet()
        val pairs = LinkedHashSet<Pair<String, ApprovalCandidate>>()
        for (owner in owners) {
            val logs = failSoft { reads.indexed(chain, owner, head) } ?: continue
            logs.filter { it.owner == owner && it.token in checked }.forEach { pairs += owner to ApprovalCandidate(it.token, it.spender) }
        }
        val rows = pairs.mapNotNull { (owner, candidate) ->
            val allowance = failSoft { reads.allowance(chain, candidate.token, owner, candidate.spender, minBlock = head) }
            if (allowance != null && allowance.signum() > 0) ApprovalRow(chain.chainId, candidate.token, owner, candidate.spender, allowance) else null
        }
        if (rows.isNotEmpty()) found(rows)
    }

    /** [read]'s value, or null when it fails. Cancellation still ends the caller. */
    private inline fun <T> failSoft(read: () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun checked(chain: EvmChain, tokens: List<String>, owners: List<String>, head: Long, deadline: Long): ApprovalCheck {
        val hash = ApprovalCache.tokensHash(tokens)
        // The last blocks are read again next time, as a reorganisation can still replace them.
        val settled = head - TxStore.finalityOf(NetworkId(Networks.evm(chain.chainId), chain.testnet))
        // A cache entry of another token set restarts its owner at block 0.
        val entries = owners.associateWith { owner -> cache.read(chain.chainId, owner)?.takeIf { it.tokens == hash } }
        val candidates = LinkedHashSet<Pair<String, ApprovalCandidate>>()
        for ((owner, entry) in entries) entry?.candidates?.forEach { candidates += owner to it }
        val checkedTokens = tokens.toSet()
        for ((from, group) in owners.groupBy { (entries[it]?.scannedTo ?: -1L) + 1 }) {
            val erc20 = if (from > head) LogRead(emptyList(), from - 1) else logs(from, head, deadline) { start, end -> reads.logs(chain, tokens, group, start, end) }
            val permit2 = if (from > head) LogRead(emptyList(), from - 1) else logs(from, head, deadline) { start, end -> reads.permit2Logs(chain, group, start, end) }
            erc20.logs.forEach { candidates += it.owner to ApprovalCandidate(it.token, it.spender) }
            // Permit2 names every token; only the checked ones are listed, as for ERC-20 approvals.
            permit2.logs.filter { it.token in checkedTokens }.forEach { candidates += it.owner to ApprovalCandidate(it.token, it.spender, permit2 = true) }
            val readTo = minOf(erc20.readTo, permit2.readTo)
            for (owner in group) {
                cache.write(
                    ApprovalEntry(
                        kind = ApprovalCache.KIND,
                        chainId = chain.chainId,
                        owner = owner,
                        scannedTo = maxOf(from - 1, minOf(readTo, settled)),
                        tokens = hash,
                        candidates = candidates.filter { it.first == owner }.map { it.second },
                    ),
                )
            }
            if (readTo < head) return ApprovalCheck.Incomplete
        }
        // An endpoint behind the head could answer from before an approval and read it as revoked, so each allowance is asked of one that holds it (#3179).
        // The head block's time, read once and only for a Permit2 allowance above 0.
        var headTime: Long? = null
        val rows = candidates.mapNotNull { (owner, candidate) ->
            if (candidate.permit2) {
                val held = reads.permit2Allowance(chain, candidate.token, owner, candidate.spender, minBlock = head)
                if (held.amount.signum() == 0) return@mapNotNull null
                // Permit2 refuses to move an allowance once the block time is past its expiration, and later blocks never have an earlier time.
                val time = headTime ?: reads.blockTime(chain, head).also { headTime = it }
                if (held.expiration < time) null else ApprovalRow(chain.chainId, candidate.token, owner, candidate.spender, held.amount, permit2 = true)
            } else {
                val allowance = reads.allowance(chain, candidate.token, owner, candidate.spender, minBlock = head)
                if (allowance.signum() > 0) ApprovalRow(chain.chainId, candidate.token, owner, candidate.spender, allowance) else null
            }
        }
        return ApprovalCheck.Done(rows)
    }

    /** The events read from [from] up, and the last block read: [head] when every window was read, lower when a one-block window failed, [MAX_WINDOWS] windows were tried or the deadline passed. */
    private class LogRead(val logs: List<ApprovalLog>, val readTo: Long)

    /** The events [read] gives for each window from [from] to [head], each window read as the class says. */
    private suspend fun logs(from: Long, head: Long, deadline: Long, read: suspend (Long, Long) -> List<ApprovalLog>): LogRead {
        val logs = ArrayList<ApprovalLog>()
        var start = from
        var size = head - from + 1
        var windows = 0
        while (start <= head) {
            if (++windows > MAX_WINDOWS || clock.nowMs() >= deadline) break
            val end = start + minOf(size, head - start + 1) - 1
            val window = try {
                read(start, end)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (window == null) {
                if (end == start) break
                size = (end - start + 1) / 2
                continue
            }
            logs += window
            start = end + 1
            val left = head - start + 1
            size = if (size > left / 2) left else size * 2
        }
        return LogRead(logs, start - 1)
    }
}
