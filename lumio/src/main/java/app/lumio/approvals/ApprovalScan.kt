package app.lumio.approvals

import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.tx.TxStore
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.tokens.Erc20
import java.math.BigInteger
import kotlin.coroutines.cancellation.CancellationException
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
}

/** [ApprovalReads] through the app's EVM reads, at the priority of a screen the owner is looking at. */
class EvmApprovalReads(private val reads: EvmReads) : ApprovalReads {
    override suspend fun head(chain: EvmChain): Long = reads.head(chain)

    override suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, fromBlock: Long, toBlock: Long): List<ApprovalLog> =
        reads.approvalLogs(chain, tokens, owners, fromBlock, toBlock)

    override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger =
        Erc20.allowanceOf(reads.heldCall(chain, token, Erc20.allowance(owner, spender), minBlock))
}

/** One open approval: [spender] may take up to [allowance] of [owner]'s [token] on [chainId], as an allowance read answered it. Addresses in lower case. */
data class ApprovalRow(val chainId: Long, val token: String, val owner: String, val spender: String, val allowance: BigInteger)

/** Where the check of one network stands. */
sealed interface ApprovalCheck {
    /** Not started yet. */
    data object Waiting : ApprovalCheck

    /** Reading. */
    data object Checking : ApprovalCheck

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
 * one-block window ends the network as [ApprovalCheck.Incomplete]. Each token and spender an event named, and each one the cache named, gets an
 * allowance read from an endpoint that holds the head; an allowance above 0 is a row. Any failure leaves the network incomplete, never with fewer rows.
 */
class ApprovalScan(private val reads: ApprovalReads, private val cache: ApprovalCache) {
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
                set(target.chain.chainId, ApprovalCheck.Checking)
                set(target.chain.chainId, network(target.chain, target.tokens, owners))
            }
        }
    }

    /** The check of one network: [ApprovalCheck.Done] or [ApprovalCheck.Incomplete]. */
    suspend fun network(chain: EvmChain, tokens: List<String>, owners: List<String>): ApprovalCheck = try {
        checked(chain, tokens.map { it.lowercase() }.distinct().sorted(), owners.map { it.lowercase() }.distinct())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ApprovalCheck.Incomplete
    }

    private suspend fun checked(chain: EvmChain, tokens: List<String>, owners: List<String>): ApprovalCheck {
        if (tokens.isEmpty() || owners.isEmpty()) return ApprovalCheck.Done(emptyList())
        val hash = ApprovalCache.tokensHash(tokens)
        val head = reads.head(chain)
        // The last blocks are read again next time, as a reorganisation can still replace them.
        val settled = head - TxStore.finalityOf(NetworkId(Networks.evm(chain.chainId), chain.testnet))
        // A cache entry of another token set restarts its owner at block 0.
        val entries = owners.associateWith { owner -> cache.read(chain.chainId, owner)?.takeIf { it.tokens == hash } }
        val candidates = LinkedHashSet<Pair<String, ApprovalCandidate>>()
        for ((owner, entry) in entries) entry?.candidates?.forEach { candidates += owner to it }
        for ((from, group) in owners.groupBy { (entries[it]?.scannedTo ?: -1L) + 1 }) {
            val read = if (from > head) LogRead(emptyList(), from - 1) else logs(chain, tokens, group, from, head)
            read.logs.forEach { candidates += it.owner to ApprovalCandidate(it.token, it.spender) }
            for (owner in group) {
                cache.write(
                    ApprovalEntry(
                        kind = ApprovalCache.KIND,
                        chainId = chain.chainId,
                        owner = owner,
                        scannedTo = maxOf(from - 1, minOf(read.readTo, settled)),
                        tokens = hash,
                        candidates = candidates.filter { it.first == owner }.map { it.second },
                    ),
                )
            }
            if (read.readTo < head) return ApprovalCheck.Incomplete
        }
        // An endpoint behind the head could answer from before an approval and read it as revoked, so each allowance is asked of one that holds it (#3179).
        val rows = candidates.mapNotNull { (owner, candidate) ->
            val allowance = reads.allowance(chain, candidate.token, owner, candidate.spender, minBlock = head)
            if (allowance.signum() > 0) ApprovalRow(chain.chainId, candidate.token, owner, candidate.spender, allowance) else null
        }
        return ApprovalCheck.Done(rows)
    }

    /** The events read from [from] up, and the last block read: [head] when every window was read, lower when a one-block window failed. */
    private class LogRead(val logs: List<ApprovalLog>, val readTo: Long)

    private suspend fun logs(chain: EvmChain, tokens: List<String>, owners: List<String>, from: Long, head: Long): LogRead {
        val logs = ArrayList<ApprovalLog>()
        var start = from
        var size = head - from + 1
        while (start <= head) {
            val end = start + minOf(size, head - start + 1) - 1
            val window = try {
                reads.logs(chain, tokens, owners, start, end)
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
